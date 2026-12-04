package ir.vigoapp.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record PlanQuoteSnapshot(
        @Column(name = "plan_id", nullable = false, updatable = false) long planId,
        @Column(name = "coach_id", nullable = false, updatable = false) long coachId,
        @Column(name = "quote_title", nullable = false, updatable = false, length = 100) String title,
        @Column(name = "quote_amount", nullable = false, updatable = false) long amount,
        @Column(name = "quote_currency", nullable = false, updatable = false, length = 3) String currency,
        @Column(name = "quote_duration_days", nullable = false, updatable = false) int durationDays) {}
