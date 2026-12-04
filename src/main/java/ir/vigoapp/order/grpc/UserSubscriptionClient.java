package ir.vigoapp.order.grpc;

import com.google.protobuf.Timestamp;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor;
import io.micrometer.observation.ObservationRegistry;
import ir.vigoapp.contracts.user.v1.ActivatePlanSubscriptionRequest;
import ir.vigoapp.contracts.user.v1.UserServiceGrpc;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.io.File;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "app.order.fake-payment-enabled", havingValue = "true")
public class UserSubscriptionClient {
    private final ManagedChannel channel;
    private final UserServiceGrpc.UserServiceBlockingStub client;
    private final int timeoutMs;

    public UserSubscriptionClient(UserGrpcProperties properties, ObservationRegistry observations,
                                  OrderGrpcTransport transport) throws SSLException {
        if (properties.host().isBlank() || properties.port() <= 0 || properties.port() > 65535
                || properties.timeoutMs() <= 0) {
            throw new IllegalStateException("User gRPC requires a valid host, port and positive timeout");
        }
        var builder = NettyChannelBuilder.forAddress(properties.host(), properties.port());
        if (transport.plaintext()) {
            builder.usePlaintext();
        } else {
            builder.sslContext(GrpcSslContexts.forClient()
                    .keyManager(tlsFile(properties.certificate()), tlsFile(properties.privateKey()))
                    .trustManager(tlsFile(properties.trustCertificate()))
                    .build());
        }
        channel = builder.disableRetry().intercept(new ObservationGrpcClientInterceptor(observations)).build();
        client = UserServiceGrpc.newBlockingStub(channel);
        timeoutMs = properties.timeoutMs();
    }

    public void activate(long purchaseReference, long orderId, Instant settledAt) {
        var request = ActivatePlanSubscriptionRequest.newBuilder()
                .setPurchaseReference(purchaseReference)
                .setOrderId(orderId)
                .setSettledAt(Timestamp.newBuilder().setSeconds(settledAt.getEpochSecond()).setNanos(settledAt.getNano()))
                .build();
        try {
            send(request);
        } catch (StatusRuntimeException failure) {
            var status = failure.getStatus().getCode();
            if (status != Status.Code.UNAVAILABLE && status != Status.Code.DEADLINE_EXCEEDED) {
                throw failure;
            }
            send(request);
        }
    }

    private void send(ActivatePlanSubscriptionRequest request) {
        client.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS).activatePlanSubscription(request);
    }

    @PreDestroy
    void close() {
        channel.shutdownNow();
    }

    private static File tlsFile(String path) {
        var file = new File(path);
        if (!file.isFile() || !file.canRead()) {
            throw new IllegalStateException("User gRPC requires readable Order client certificate, private key and User server CA files");
        }
        return file;
    }
}
