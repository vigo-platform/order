package ir.vigoapp.order.security;

import ir.vigoapp.order.domain.Role;
import ir.vigoapp.order.dto.Envelope;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTypeValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;

import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    JwtDecoder jwtDecoder(@Value("${app.jwt.jwks-uri}") String jwksUri,
                          @Value("${app.jwt.issuer}") String issuer,
                          @Value("${app.jwt.audience}") String audience) {
        if (jwksUri.isBlank() || issuer.isBlank() || audience.isBlank()) {
            throw new IllegalStateException("JWT trust configuration required");
        }
        var decoder = NimbusJwtDecoder.withJwkSetUri(jwksUri).jwsAlgorithm(SignatureAlgorithm.RS256)
                .validateType(false).build();
        decoder.setJwtValidator(tokenValidator(issuer, audience));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> tokenValidator(String issuer, String audience) {
        return JwtValidators.createDefaultWithValidators(List.of(
                new JwtIssuerValidator(issuer), new JwtTypeValidator("at+jwt"), jwt -> validateClaims(jwt, audience)));
    }

    private static OAuth2TokenValidatorResult validateClaims(Jwt jwt, String audience) {
        try {
            String subject = jwt.getSubject();
            long actorId = Long.parseLong(subject);
            if (actorId > 0 && Long.toString(actorId).equals(subject) && "access".equals(jwt.getClaim("token_use"))
                    && jwt.getExpiresAt() != null && jwt.getAudience().contains(audience) && !signedRoles(jwt).isEmpty()) {
                return OAuth2TokenValidatorResult.success();
            }
        } catch (IllegalArgumentException | ClassCastException | NullPointerException ignored) {
            // Return the same error for every malformed claim.
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid access token claims", null));
    }

    private static List<Role> signedRoles(Jwt jwt) {
        if (!(jwt.getClaims().get("roles") instanceof List<?> roles)) {
            throw new IllegalArgumentException("Expected a roles array");
        }
        return roles.stream().map(role -> Role.valueOf((String) role)).toList();
    }

    private static JwtAuthenticationToken authentication(Jwt jwt) {
        var authorities = signedRoles(jwt).stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList();
        return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectMapper json, Environment environment) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(GET, "/actuator/health", "/actuator/health/liveness",
                                "/actuator/health/readiness", "/actuator/prometheus")
                        .access((authentication, context) -> new AuthorizationDecision(
                                context.getRequest().getLocalPort() ==
                                        environment.getProperty("local.management.port", Integer.class, -1)))
                        .requestMatchers(GET, "/api/v1/orders", "/api/v1/orders/{order_id}")
                        .hasAnyRole("ATHLETE", "ADMIN")
                        .requestMatchers(POST, "/api/v1/orders/{order_id}/fake-payment").hasRole("ATHLETE")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> writeError(json, request, response, HttpStatus.UNAUTHORIZED, error))
                        .accessDeniedHandler((request, response, error) -> writeError(json, request, response, HttpStatus.FORBIDDEN, error)))
                .oauth2ResourceServer(resource -> resource
                        .authenticationEntryPoint((request, response, error) -> writeError(json, request, response, HttpStatus.UNAUTHORIZED, error))
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(SecurityConfig::authentication)));
        return http.build();
    }

    private static void writeError(ObjectMapper json, HttpServletRequest request, HttpServletResponse response,
                                   HttpStatus status, Exception error) throws IOException {
        boolean unauthorized = status == HttpStatus.UNAUTHORIZED;
        var event = log.atWarn().addKeyValue("event", unauthorized ? "authentication_required" : "access_denied")
                .addKeyValue("result", "REJECTED").addKeyValue("status", status.value())
                .addKeyValue("reason", error.getClass().getSimpleName()).addKeyValue("http_method", request.getMethod())
                .addKeyValue("ip_address", request.getRemoteAddr());
        var path = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (path != null) {
            event.addKeyValue("path", path);
        }
        if (request.getUserPrincipal() != null) {
            event.addKeyValue("actor_user_id", request.getUserPrincipal().getName());
        }
        event.log(unauthorized ? "Order API request requires authentication." : "Order API request access denied.");

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (unauthorized) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        json.writeValue(response.getOutputStream(), unauthorized
                ? Envelope.error("UNAUTHORIZED", "Authentication required", "احراز هویت لازم است", null)
                : Envelope.error("FORBIDDEN", "Access denied", "دسترسی مجاز نیست", null));
    }
}
