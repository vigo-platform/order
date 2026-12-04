package ir.vigoapp.order.api;

import io.grpc.Status;
import ir.vigoapp.order.domain.OrderStatus;
import ir.vigoapp.order.dto.OrderDetails;
import ir.vigoapp.order.dto.OrderFilter;
import ir.vigoapp.order.dto.OrderPage;
import ir.vigoapp.order.grpc.UserSubscriptionClient;
import ir.vigoapp.order.security.SecurityConfig;
import ir.vigoapp.order.service.FakePaymentService;
import ir.vigoapp.order.service.PlanOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static ir.vigoapp.order.domain.SubscriptionActivationStatus.ACTIVATED;
import static ir.vigoapp.order.domain.SubscriptionActivationStatus.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PlanOrderController.class, properties = {
        "app.jwt.jwks-uri=https://auth.example.test/.well-known/jwks.json",
        "app.jwt.issuer=auth.example.test", "app.jwt.audience=vigo-api", "logging.vector.destination="
})
@Import({SecurityConfig.class, FakePaymentService.class})
class PlanOrderApiTest {
    private static final String ORDERS = "/api/v1/orders";
    private static final Instant SETTLED_AT = Instant.parse("2026-10-10T10:11:12.123456Z");
    private static final OrderDetails.Plan PLAN = new OrderDetails.Plan(41, 9, "برنامه تمرین", 350_000, "IRR", 30);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PlanOrderService orders;

    @MockitoBean
    private UserSubscriptionClient users;

    @Test
    void showsTheOriginalPlanAndPriceUsingTheAuthenticatedAthleteScope() throws Exception {
        when(orders.details(17L, 42L)).thenReturn(new OrderDetails(17, 91, 42, OrderStatus.CREATED,
                PLAN, SETTLED_AT.minusSeconds(30), null, null));

        mvc.perform(get(ORDERS + "/17").with(actor("42", "ATHLETE")).header("X-User-Id", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderId").value(17))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.plan.title").value("برنامه تمرین"))
                .andExpect(jsonPath("$.data.plan.amount").value(350_000))
                .andExpect(jsonPath("$.data.plan.currency").value("IRR"));
        mvc.perform(get(ORDERS + "/17").with(actor("42", "COACH"))).andExpect(status().isForbidden());
        mvc.perform(get(ORDERS + "/0").with(actor("42", "ATHLETE"))).andExpect(status().isBadRequest());
    }

    @Test
    void bindsFiltersAndPaginatesInTheCallerScope() throws Exception {
        var filter = new OrderFilter(null, null, 9L, 41L, null, "برنامه تمرین", 0L, "IRR", OrderStatus.CREATED);
        when(orders.list(null, filter, 3, 5)).thenReturn(new OrderPage(List.of(), 3, 5, 0, 0));
        when(orders.list(42L, filter, 0, 20)).thenReturn(new OrderPage(List.of(), 0, 20, 0, 0));

        mvc.perform(get(ORDERS).with(actor("1", "ADMIN")).param("athleteId", "9").param("planId", "41")
                        .param("title", "برنامه تمرین").param("amount", "0").param("currency", "IRR")
                        .param("status", "CREATED").param("page", "3").param("size", "5"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page").value(3));
        mvc.perform(get(ORDERS).with(actor("42", "ATHLETE")).param("athleteId", "9").param("planId", "41")
                        .param("title", "برنامه تمرین").param("amount", "0").param("currency", "IRR").param("status", "CREATED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.size").value(20));
        mvc.perform(get(ORDERS).with(actor("42", "ATHLETE")).param("status", "unexpected"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ORDERS).with(actor("42", "ATHLETE")).param("athleteId", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ORDERS).with(actor("42", "ATHLETE")).param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void resumesActivationAfterUserFailureAndReplaysConfirmedPayment() throws Exception {
        var createdAt = SETTLED_AT.minusSeconds(30);
        var pending = new OrderDetails(17, 91, 42, OrderStatus.SETTLED, PLAN, createdAt, SETTLED_AT, PENDING);
        var active = new OrderDetails(17, 91, 42, OrderStatus.SETTLED, PLAN, createdAt, SETTLED_AT, ACTIVATED);
        when(orders.settleFakePayment(17, 42)).thenReturn(pending, pending, active);
        when(orders.confirmActivation(17, 42)).thenReturn(active);
        doThrow(Status.UNAVAILABLE.asRuntimeException()).doNothing().when(users).activate(91, 17, SETTLED_AT);

        mvc.perform(post(ORDERS + "/17/fake-payment").with(actor("1", "ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post(ORDERS + "/17/fake-payment").with(actor("42", "ATHLETE")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_ACTIVATION_PENDING"));
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(ORDERS + "/17/fake-payment").with(actor("42", "ATHLETE")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("SETTLED"))
                    .andExpect(jsonPath("$.data.subscriptionActivationStatus").value("ACTIVATED"));
        }
        verify(users, times(2)).activate(91, 17, SETTLED_AT);
        verify(orders).confirmActivation(17, 42);
    }

    @Test
    void disabledTestPaymentDoesNotAccessOrders() {
        var disabled = new FakePaymentService(orders, Optional.empty());
        assertThatThrownBy(() -> disabled.pay(17, 42)).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.status().value()).isEqualTo(404));
        verifyNoInteractions(orders);
    }

    private static JwtRequestPostProcessor actor(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject)).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
