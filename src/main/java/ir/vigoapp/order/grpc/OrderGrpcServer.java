package ir.vigoapp.order.grpc;

import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcServerInterceptor;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.concurrent.TimeUnit;

@Component("grpcHealthIndicator")
public class OrderGrpcServer implements SmartLifecycle, HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(OrderGrpcServer.class);
    private final OrderGrpcEndpoint endpoint;
    private final OrderGrpcProperties properties;
    private final ObservationRegistry observations;
    private final OrderGrpcTransport transport;
    private volatile Server server;

    public OrderGrpcServer(OrderGrpcEndpoint endpoint, OrderGrpcProperties properties, ObservationRegistry observations,
                           OrderGrpcTransport transport) {
        this.endpoint = endpoint;
        this.properties = properties;
        this.observations = observations;
        this.transport = transport;
    }

    @Override
    public synchronized void start() {
        if (isRunning()) {
            return;
        }
        String transportName = transport.plaintext() ? "plaintext" : "mtls";
        try {
            var address = new InetSocketAddress(properties.bindAddress(), properties.port());
            var builder = NettyServerBuilder.forAddress(address)
                    .maxInboundMessageSize(64 * 1024).maxConcurrentCallsPerConnection(100);
            var observation = new ObservationGrpcServerInterceptor(observations);
            if (transport.plaintext()) {
                builder.addService(ServerInterceptors.interceptForward(endpoint, observation));
            } else {
                var identity = userServiceIdentity();
                var tls = GrpcSslContexts.forServer(tlsFile(properties.certificate()), tlsFile(properties.privateKey()))
                        .trustManager(tlsFile(properties.trustCertificate())).clientAuth(ClientAuth.REQUIRE).build();
                builder.sslContext(tls).addService(ServerInterceptors.interceptForward(endpoint,
                        new UserServiceInterceptor(identity), observation));
            }
            server = builder.build().start();
            log.atInfo().addKeyValue("event", "grpc_server_started").addKeyValue("transport", transportName)
                    .addKeyValue("bind_address", address.getHostString()).addKeyValue("port", server.getPort())
                    .log("Order gRPC server is listening.");
        } catch (IOException | RuntimeException failure) {
            log.atError().addKeyValue("event", "grpc_server_start_failed").addKeyValue("transport", transportName)
                    .addKeyValue("reason", failure.getClass().getSimpleName()).log("Order gRPC server could not start.");
            throw new IllegalStateException("Order gRPC startup failed. Check transport configuration and listen address.", failure);
        }
    }

    private String userServiceIdentity() {
        var identity = URI.create(properties.userServiceIdentity());
        if (!"spiffe".equals(identity.getScheme()) || identity.getHost() == null
                || identity.getPath() == null || identity.getPath().isBlank() || identity.getUserInfo() != null
                || identity.getPort() != -1 || identity.getQuery() != null || identity.getFragment() != null) {
            throw new IllegalStateException("Order gRPC requires the exact User SPIFFE URI SAN");
        }
        return identity.toString();
    }

    private static File tlsFile(String path) {
        var file = new File(path);
        if (!file.isFile() || !file.canRead()) {
            throw new IllegalStateException("Order gRPC requires readable server certificate, private key and client CA files");
        }
        return file;
    }

    @Override
    public synchronized void stop() {
        var active = server;
        if (active == null) {
            return;
        }
        active.shutdown();
        try {
            if (!active.awaitTermination(15, TimeUnit.SECONDS)) {
                active.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException failure) {
            active.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            server = null;
        }
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    @Override
    public boolean isRunning() {
        var active = server;
        return active != null && !active.isShutdown();
    }

    @Override
    public Health health() {
        return isRunning() ? Health.up().build() : Health.down().build();
    }

    int port() {
        return server.getPort();
    }
}
