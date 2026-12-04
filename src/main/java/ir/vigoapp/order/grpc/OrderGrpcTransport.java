package ir.vigoapp.order.grpc;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

@Component
public class OrderGrpcTransport {
    private final boolean plaintext;

    public OrderGrpcTransport(@Value("${app.order.grpc.dev-plaintext-enabled:false}") boolean plaintext,
                              Environment environment) {
        if (plaintext && (!Arrays.asList(environment.getActiveProfiles()).contains("dev")
                || environment.matchesProfiles("prod | production"))) {
            throw new IllegalStateException("Order gRPC plaintext requires the dev profile without a production profile");
        }
        this.plaintext = plaintext;
    }

    boolean plaintext() {
        return plaintext;
    }
}
