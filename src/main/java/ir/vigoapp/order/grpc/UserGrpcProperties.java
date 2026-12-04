package ir.vigoapp.order.grpc;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.order.user-grpc")
public record UserGrpcProperties(String host, int port, int timeoutMs, String certificate,
                                 String privateKey, String trustCertificate) {}
