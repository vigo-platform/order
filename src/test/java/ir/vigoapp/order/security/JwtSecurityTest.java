package ir.vigoapp.order.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.SET_COOKIE;
import static org.springframework.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = JwtSecurityTest.Probe.class, properties = {
        "app.jwt.jwks-uri=https://auth.example.test/.well-known/jwks.json",
        "app.jwt.issuer=auth.example.test",
        "app.jwt.audience=vigo-api",
        "local.management.port=8087",
        "logging.vector.destination="
})
@Import({SecurityConfig.class, JwtSecurityTest.Keys.class, JwtSecurityTest.Probe.class})
@ExtendWith(OutputCaptureExtension.class)
class JwtSecurityTest {
    private static final String ISSUER = "auth.example.test";
    private static final String AUDIENCE = "vigo-api";
    private static final String ORDERS = "/api/v1/orders";
    private static final String HEALTH = "/actuator/health";
    private static final KeyPair SIGNING_KEY = keyPair();

    @Autowired
    private MockMvc mvc;

    @Test
    void forgedIdentityHeadersCannotAuthenticate() throws Exception {
        mvc.perform(post(ORDERS).header("X-User-Id", "7").header("X-User-Role", "ADMIN"))
                .andExpect(status().isUnauthorized()).andExpect(header().string(WWW_AUTHENTICATE, "Bearer"))
                .andExpect(header().doesNotExist(SET_COOKIE)).andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED")).andExpect(jsonPath("$.messageFa").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    void signedIdentityAndRolesAreLoadedAndUnregisteredRoutesStayClosed(CapturedOutput output) throws Exception {
        String token = sign(SIGNING_KEY, "at+jwt", claims -> claims.claim("roles", List.of("ATHLETE", "COACH")));
        mvc.perform(get(HEALTH).with(request -> {
                    request.setLocalPort(8087);
                    return request;
                }).header(AUTHORIZATION, "Bearer " + token).header("X-User-Id", "999").header("X-User-Role", "ADMIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.actor").value("42"))
                .andExpect(jsonPath("$.roles.length()").value(2))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_ATHLETE"))
                .andExpect(jsonPath("$.roles[1]").value("ROLE_COACH"));

        mvc.perform(post(ORDERS + "/private-path-marker").queryParam("q", "private-query-marker")
                        .header(AUTHORIZATION, "Bearer " + token).content("private-body-marker"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.messageFa").isNotEmpty()).andExpect(header().doesNotExist(SET_COOKIE));
        assertThat(output.getOut()).contains("event=\"access_denied\"", "actor_user_id=\"42\"")
                .doesNotContain(token, "private-path-marker", "private-query-marker", "private-body-marker");
    }

    @Test
    void rejectsTokensWithInvalidClaims() throws Exception {
        List<Consumer<JWTClaimsSet.Builder>> invalidClaims = List.of(
                claims -> claims.issuer("another-issuer"),
                claims -> claims.audience("another-audience"),
                claims -> claims.expirationTime(Date.from(Instant.now().minusSeconds(120))),
                claims -> claims.expirationTime(null),
                claims -> claims.notBeforeTime(Date.from(Instant.now().plusSeconds(120))),
                claims -> claims.subject("042"),
                claims -> claims.subject("0"),
                claims -> claims.claim("token_use", "refresh"),
                claims -> claims.claim("roles", List.of()),
                claims -> claims.claim("roles", List.of("ATHLETE", "ROOT")),
                claims -> claims.claim("roles", List.of(42)),
                claims -> claims.claim("roles", "ATHLETE")
        );
        for (var claims : invalidClaims) {
            reject(sign(SIGNING_KEY, "at+jwt", claims));
        }
        reject(sign(SIGNING_KEY, "JWT", claims -> {}));
    }

    @Test
    void rejectsWrongSigningKeyAndOtherAlgorithms() throws Exception {
        reject(sign(keyPair(), "at+jwt", claims -> {}));
        var claims = claims().build();
        reject(new PlainJWT(claims).serialize());
        var hmac = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(new JOSEObjectType("at+jwt")).build(), claims);
        hmac.sign(new MACSigner(new byte[32]));
        reject(hmac.serialize());
    }

    @Test
    void managementProbeOnlyAllowsGetOnTheManagementListener() throws Exception {
        mvc.perform(get(HEALTH).header("X-Forwarded-Port", "8087")).andExpect(status().isUnauthorized());
        mvc.perform(post(HEALTH).with(request -> {
            request.setLocalPort(8087);
            return request;
        })).andExpect(status().isUnauthorized());
        mvc.perform(get(HEALTH).with(request -> {
            request.setLocalPort(8087);
            return request;
        })).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    private void reject(String token) throws Exception {
        mvc.perform(post(ORDERS).header(AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    private static JWTClaimsSet.Builder claims() {
        var now = Instant.now();
        return new JWTClaimsSet.Builder().subject("42").issuer(ISSUER).audience(AUDIENCE)
                .issueTime(Date.from(now)).notBeforeTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(600)))
                .claim("token_use", "access").claim("roles", List.of("ATHLETE"));
    }

    private static String sign(KeyPair key, String type, Consumer<JWTClaimsSet.Builder> customize) throws Exception {
        var claims = claims();
        customize.accept(claims);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType(type)).build(), claims.build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) key.getPrivate()));
        return jwt.serialize();
    }

    private static KeyPair keyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    @TestConfiguration
    static class Keys {
        @Bean
        @Primary
        JwtDecoder signedTokenDecoder() {
            var decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) SIGNING_KEY.getPublic()).validateType(false).build();
            decoder.setJwtValidator(SecurityConfig.tokenValidator(ISSUER, AUDIENCE));
            return decoder;
        }
    }

    @RestController
    static class Probe {
        @GetMapping(HEALTH)
        Map<String, ?> health(JwtAuthenticationToken token) {
            if (token == null) {
                return Map.of("status", "UP");
            }
            return Map.of("status", "UP", "actor", token.getName(),
                    "roles", token.getAuthorities().stream().map(authority -> authority.getAuthority())
                            .filter(authority -> authority.startsWith("ROLE_")).toList());
        }
    }
}
