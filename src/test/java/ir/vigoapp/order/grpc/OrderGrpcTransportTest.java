package ir.vigoapp.order.grpc;

import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderGrpcTransportTest {
    @Test
    void devProfileStillDefaultsToMutualTls() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("dev");

        assertThat(new OrderGrpcTransport(false, environment).plaintext()).isFalse();
        assertThat(new OrderGrpcTransport(true, environment).plaintext()).isTrue();
    }

    @Test
    void rejectsPlaintextWithoutAnExplicitDevProfile() {
        var environment = new MockEnvironment();
        environment.setDefaultProfiles("dev");

        assertThatThrownBy(() -> new OrderGrpcTransport(true, environment))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("dev profile");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void productionRejectsPlaintextEvenWithDevActive(String productionProfile) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("dev", productionProfile);

        assertThatThrownBy(() -> new OrderGrpcTransport(true, environment))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("dev profile");
    }

    @Test
    void activationClientCanStartWithoutPemFilesInDev() throws Exception {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        var properties = new UserGrpcProperties("localhost", 50051, 2000, "", "", "");

        var client = new UserSubscriptionClient(properties, ObservationRegistry.NOOP,
                new OrderGrpcTransport(true, environment));
        client.close();
        assertThatThrownBy(() -> new UserSubscriptionClient(properties, ObservationRegistry.NOOP,
                new OrderGrpcTransport(false, environment)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("readable Order client certificate");
    }
}
