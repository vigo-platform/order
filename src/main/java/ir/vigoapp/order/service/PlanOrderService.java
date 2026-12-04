package ir.vigoapp.order.service;

import ir.vigoapp.order.entity.PlanOrderEntity;
import ir.vigoapp.order.entity.PlanQuoteSnapshot;
import ir.vigoapp.order.repository.PlanOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.regex.Pattern;

import static ir.vigoapp.order.service.OrderFailure.Reason.*;

@Service
public class PlanOrderService {
    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");
    private final PlanOrderRepository orders;

    public PlanOrderService(PlanOrderRepository orders) {
        this.orders = orders;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Creation create(long purchaseReference, long athleteId, PlanQuoteSnapshot quote) {
        if (purchaseReference <= 0 || athleteId <= 0) {
            throw new OrderFailure(INVALID_ARGUMENT, "Purchase reference and athlete ID must be positive");
        }
        if (quote == null || quote.planId() <= 0 || quote.coachId() <= 0 || quote.amount() < 0
                || quote.durationDays() <= 0 || quote.title().isBlank() || quote.title().indexOf('\0') >= 0
                || quote.title().codePointCount(0, quote.title().length()) > 100
                || !CURRENCY_CODE.matcher(quote.currency()).matches()) {
            throw new OrderFailure(INVALID_ARGUMENT, "Invalid plan quote");
        }

        var existing = orders.findByPurchaseReference(purchaseReference);
        if (existing.isPresent()) {
            return resolve(existing.get(), athleteId, quote, false);
        }
        if (!"IRR".equals(quote.currency())) {
            throw new OrderFailure(UNSUPPORTED_CURRENCY, "Unsupported order currency");
        }

        boolean created = orders.insertIfAbsent(purchaseReference, athleteId, quote.planId(), quote.coachId(),
                quote.title(), quote.amount(), quote.currency(), quote.durationDays()) == 1;
        // A separate READ COMMITTED statement sees the winning row after a concurrent insert commits.
        return resolve(orders.findByPurchaseReference(purchaseReference).orElseThrow(), athleteId, quote, created);
    }

    private static Creation resolve(PlanOrderEntity order, long athleteId, PlanQuoteSnapshot quote, boolean created) {
        if (order.athleteId() != athleteId || !quote.equals(order.quote())) {
            throw new OrderFailure(CONFLICT, "Purchase reference already has an order with different purchase details");
        }
        return new Creation(order, created);
    }

    public record Creation(PlanOrderEntity order, boolean created) {}
}
