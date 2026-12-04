package ir.vigoapp.order.service;

import ir.vigoapp.order.api.ApiException;
import ir.vigoapp.order.domain.OrderStatus;
import ir.vigoapp.order.domain.SubscriptionActivationStatus;
import ir.vigoapp.order.dto.OrderDetails;
import ir.vigoapp.order.dto.OrderFilter;
import ir.vigoapp.order.dto.OrderPage;
import ir.vigoapp.order.entity.PlanOrderEntity;
import ir.vigoapp.order.entity.PlanQuoteSnapshot;
import ir.vigoapp.order.repository.PlanOrderRepository;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

    @Transactional(readOnly = true)
    public OrderDetails details(long orderId, Long ownerId) {
        var order = ownerId == null ? orders.findById(orderId) : orders.findByIdAndAthleteId(orderId, ownerId);
        return OrderDetails.from(order.orElseThrow(PlanOrderService::notFound));
    }

    @Transactional(readOnly = true)
    public OrderPage list(Long ownerId, OrderFilter filter, int page, int size) {
        if ((long) page * size > Integer.MAX_VALUE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Page offset is out of range", "شماره صفحه خارج از محدوده است");
        }
        Specification<PlanOrderEntity> criteria = (order, query, cb) -> {
            Path<PlanQuoteSnapshot> quote = order.get("quote");
            return cb.and(
                    matches(cb, order.get("athleteId"), ownerId),
                    matches(cb, order.get("id"), filter.orderId()),
                    matches(cb, order.get("purchaseReference"), filter.purchaseReference()),
                    matches(cb, order.get("athleteId"), filter.athleteId()),
                    matches(cb, quote.get("planId"), filter.planId()),
                    matches(cb, quote.get("coachId"), filter.coachId()),
                    matches(cb, quote.get("title"), filter.title()),
                    matches(cb, quote.get("amount"), filter.amount()),
                    matches(cb, quote.get("currency"), filter.currency()),
                    matches(cb, order.get("status"), filter.status())
            );
        };
        var pagination = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        return OrderPage.from(orders.findAll(criteria, pagination).map(OrderDetails::from));
    }

    private static Predicate matches(CriteriaBuilder cb, Path<?> field, Object value) {
        return value == null ? cb.conjunction() : cb.equal(field, value);
    }

    @Transactional
    public OrderDetails settleFakePayment(long orderId, long athleteId) {
        var order = orders.lockOwnedOrder(orderId, athleteId).orElseThrow(PlanOrderService::notFound);
        if (order.status() == OrderStatus.CREATED) {
            order.settleFakePayment(Instant.now().truncatedTo(ChronoUnit.MICROS));
        } else if (order.subscriptionActivationStatus() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_PAYABLE",
                    "Order is not awaiting payment", "سفارش در انتظار پرداخت نیست");
        }
        return OrderDetails.from(order);
    }

    @Transactional
    public OrderDetails confirmActivation(long orderId, long athleteId) {
        var order = orders.lockOwnedOrder(orderId, athleteId).orElseThrow(PlanOrderService::notFound);
        if (order.subscriptionActivationStatus() == SubscriptionActivationStatus.PENDING) {
            order.confirmSubscriptionActivation();
        }
        return OrderDetails.from(order);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found", "سفارش یافت نشد");
    }

    private static Creation resolve(PlanOrderEntity order, long athleteId, PlanQuoteSnapshot quote, boolean created) {
        if (order.athleteId() != athleteId || !quote.equals(order.quote())) {
            throw new OrderFailure(CONFLICT, "Purchase reference already has an order with different purchase details");
        }
        return new Creation(order, created);
    }

    public record Creation(PlanOrderEntity order, boolean created) {}
}
