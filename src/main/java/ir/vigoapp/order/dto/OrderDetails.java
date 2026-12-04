package ir.vigoapp.order.dto;

import ir.vigoapp.order.domain.OrderStatus;
import ir.vigoapp.order.domain.SubscriptionActivationStatus;
import ir.vigoapp.order.entity.PlanOrderEntity;

import java.time.Instant;

public record OrderDetails(long orderId, long purchaseReference, long athleteId, OrderStatus status,
                           Plan plan, Instant createdAt, Instant settledAt,
                           SubscriptionActivationStatus subscriptionActivationStatus) {
    public static OrderDetails from(PlanOrderEntity order) {
        var quote = order.quote();
        var plan = new Plan(quote.planId(), quote.coachId(), quote.title(), quote.amount(),
                quote.currency(), quote.durationDays());
        return new OrderDetails(order.id(), order.purchaseReference(), order.athleteId(), order.status(),
                plan, order.createdAt(), order.settledAt(), order.subscriptionActivationStatus());
    }

    public record Plan(long planId, long coachId, String title, long amount, String currency, int durationDays) {}
}
