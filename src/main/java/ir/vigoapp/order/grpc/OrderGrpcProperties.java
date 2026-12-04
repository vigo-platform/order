package ir.vigoapp.order.grpc;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.order.grpc")
public record OrderGrpcProperties(String bindAddress, int port, String certificate, String privateKey,
                                  String trustCertificate, String userServiceIdentity) {}
