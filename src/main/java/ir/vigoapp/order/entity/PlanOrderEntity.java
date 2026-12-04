package ir.vigoapp.order.entity;

import ir.vigoapp.order.domain.OrderStatus;
import ir.vigoapp.order.domain.SubscriptionActivationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

@Entity
@Table(name = "plan_orders")
public class PlanOrderEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(name = "purchase_reference", nullable = false, unique = true, updatable = false)
    private long purchaseReference;

    @Column(name = "athlete_id", nullable = false, updatable = false)
    private long athleteId;

    @Embedded
    private PlanQuoteSnapshot quote;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrderStatus status;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "subscription_activation_status", length = 16)
    private SubscriptionActivationStatus subscriptionActivationStatus;

    protected PlanOrderEntity() {}

    public long id() {
        return id;
    }

    public long purchaseReference() {
        return purchaseReference;
    }

    public long athleteId() {
        return athleteId;
    }

    public PlanQuoteSnapshot quote() {
        return quote;
    }

    public OrderStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant settledAt() {
        return settledAt;
    }

    public SubscriptionActivationStatus subscriptionActivationStatus() {
        return subscriptionActivationStatus;
    }

    public void settleFakePayment(Instant paidAt) {
        status = OrderStatus.SETTLED;
        settledAt = paidAt.isBefore(createdAt) ? createdAt : paidAt;
        subscriptionActivationStatus = SubscriptionActivationStatus.PENDING;
    }

    public void confirmSubscriptionActivation() {
        subscriptionActivationStatus = SubscriptionActivationStatus.ACTIVATED;
    }
}
