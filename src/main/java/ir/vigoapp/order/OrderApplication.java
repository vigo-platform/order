package ir.vigoapp.order;

import ir.vigoapp.order.grpc.OrderGrpcProperties;
import ir.vigoapp.order.grpc.UserGrpcProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({OrderGrpcProperties.class, UserGrpcProperties.class})
public class OrderApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrderApplication.class, args);
    }
}
