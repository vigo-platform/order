package ir.vigoapp.order.api;

import ir.vigoapp.order.dto.Envelope;
import ir.vigoapp.order.dto.OrderDetails;
import ir.vigoapp.order.dto.OrderFilter;
import ir.vigoapp.order.dto.OrderPage;
import ir.vigoapp.order.service.FakePaymentService;
import ir.vigoapp.order.service.PlanOrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class PlanOrderController {
    private final PlanOrderService orders;
    private final FakePaymentService payments;

    public PlanOrderController(PlanOrderService orders, FakePaymentService payments) {
        this.orders = orders;
        this.payments = payments;
    }

    @GetMapping("/{order_id}")
    public Envelope<OrderDetails> details(JwtAuthenticationToken actor,
                                          @PathVariable("order_id") @Positive long orderId) {
        return Envelope.ok(orders.details(orderId, ownerScope(actor)));
    }

    @GetMapping
    public Envelope<OrderPage> list(JwtAuthenticationToken actor, @Valid @ModelAttribute OrderFilter filter,
                                    @RequestParam(defaultValue = "0") @PositiveOrZero int page,
                                    @RequestParam(defaultValue = "20") @Positive @Max(100) int size) {
        return Envelope.ok(orders.list(ownerScope(actor), filter, page, size));
    }

    @PostMapping("/{order_id}/fake-payment")
    public Envelope<OrderDetails> fakePayment(JwtAuthenticationToken actor,
                                              @PathVariable("order_id") @Positive long orderId) {
        return Envelope.ok(payments.pay(orderId, Long.parseLong(actor.getName())));
    }

    private static Long ownerScope(JwtAuthenticationToken actor) {
        return actor.getAuthorities().stream().anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))
                ? null : Long.parseLong(actor.getName());
    }
}
