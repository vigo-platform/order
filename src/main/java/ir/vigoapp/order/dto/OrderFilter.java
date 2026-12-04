package ir.vigoapp.order.dto;

import ir.vigoapp.order.domain.OrderStatus;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record OrderFilter(@Positive Long orderId, @Positive Long purchaseReference, @Positive Long athleteId,
                          @Positive Long planId, @Positive Long coachId, @Pattern(regexp = "[^\\x00]{0,100}") String title,
                          @PositiveOrZero Long amount, @Pattern(regexp = "[A-Z]{3}") String currency,
                          OrderStatus status) {}
