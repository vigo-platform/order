package ir.vigoapp.order.service;

import io.grpc.StatusRuntimeException;
import ir.vigoapp.order.api.ApiException;
import ir.vigoapp.order.domain.SubscriptionActivationStatus;
import ir.vigoapp.order.dto.OrderDetails;
import ir.vigoapp.order.grpc.UserSubscriptionClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class FakePaymentService {
    private static final Logger log = LoggerFactory.getLogger(FakePaymentService.class);
    private final PlanOrderService orders;
    private final Optional<UserSubscriptionClient> users;

    public FakePaymentService(PlanOrderService orders, Optional<UserSubscriptionClient> users) {
        this.orders = orders;
        this.users = users;
    }

    public OrderDetails pay(long orderId, long athleteId) {
        var client = users.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND",
                "Resource not found", "منبع یافت نشد"));
        // The settlement transaction commits before the RPC. Replays always use that saved timestamp.
        var order = orders.settleFakePayment(orderId, athleteId);
        if (order.subscriptionActivationStatus() == SubscriptionActivationStatus.ACTIVATED) {
            return order;
        }

        try {
            client.activate(order.purchaseReference(), order.orderId(), order.settledAt());
        } catch (StatusRuntimeException failure) {
            var status = failure.getStatus().getCode();
            log.atWarn().addKeyValue("event", "subscription_activation_unconfirmed")
                    .addKeyValue("order_id", orderId).addKeyValue("grpc_status", status)
                    .log("User did not confirm plan subscription activation.");
            throw switch (status) {
                case UNAVAILABLE, DEADLINE_EXCEEDED -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                        "SUBSCRIPTION_ACTIVATION_PENDING", "Payment settled. Retry to confirm subscription activation",
                        "پرداخت ثبت شد. برای تأیید فعال‌سازی اشتراک دوباره تلاش کنید");
                case FAILED_PRECONDITION -> new ApiException(HttpStatus.CONFLICT, "SUBSCRIPTION_ACTIVATION_REJECTED",
                        "User rejected subscription activation", "سرویس کاربر فعال‌سازی اشتراک را رد کرد");
                default -> new ApiException(HttpStatus.BAD_GATEWAY, "SUBSCRIPTION_ACTIVATION_FAILED",
                        "User could not confirm subscription activation", "سرویس کاربر فعال‌سازی اشتراک را تأیید نکرد");
            };
        }
        return orders.confirmActivation(orderId, athleteId);
    }
}
