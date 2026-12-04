package ir.vigoapp.order.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import ir.vigoapp.contracts.order.v1.CreatePlanOrderRequest;
import ir.vigoapp.contracts.order.v1.CreatePlanOrderResponse;
import ir.vigoapp.contracts.order.v1.OrderServiceGrpc;
import ir.vigoapp.order.entity.PlanQuoteSnapshot;
import ir.vigoapp.order.service.OrderFailure;
import ir.vigoapp.order.service.PlanOrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

@Component
public class OrderGrpcEndpoint extends OrderServiceGrpc.OrderServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(OrderGrpcEndpoint.class);
    private final PlanOrderService orders;

    public OrderGrpcEndpoint(PlanOrderService orders) {
        this.orders = orders;
    }

    @Override
    public void createPlanOrder(CreatePlanOrderRequest request, StreamObserver<CreatePlanOrderResponse> response) {
        long orderId;
        try {
            if (!request.hasQuote() || !request.getQuote().hasAmount()) {
                throw new OrderFailure(OrderFailure.Reason.INVALID_ARGUMENT, "Plan quote and amount are required");
            }
            var quote = request.getQuote();
            var snapshot = new PlanQuoteSnapshot(quote.getPlanId(), quote.getCoachId(), quote.getTitle(),
                    quote.getAmount(), quote.getCurrency(), quote.getDurationDays());
            var creation = orders.create(request.getPurchaseReference(), request.getAthleteId(), snapshot);
            var order = creation.order();
            orderId = order.id();
            if (creation.created()) {
                log.atInfo().addKeyValue("event", "plan_order_created").addKeyValue("result", "SUCCESS")
                        .addKeyValue("order_id", orderId).addKeyValue("purchase_reference", order.purchaseReference())
                        .addKeyValue("order_status", order.status()).log("Plan order created.");
            }
        } catch (OrderFailure failure) {
            var status = switch (failure.reason()) {
                case INVALID_ARGUMENT -> Status.INVALID_ARGUMENT;
                case UNSUPPORTED_CURRENCY -> Status.FAILED_PRECONDITION;
                case CONFLICT -> Status.ALREADY_EXISTS;
            };
            response.onError(status.withDescription(failure.getMessage()).asRuntimeException());
            return;
        } catch (TransientDataAccessException | DataAccessResourceFailureException | CannotCreateTransactionException failure) {
            logFailure(Status.UNAVAILABLE, failure);
            response.onError(Status.UNAVAILABLE.withDescription("Order storage is temporarily unavailable").asRuntimeException());
            return;
        } catch (RuntimeException failure) {
            logFailure(Status.INTERNAL, failure);
            response.onError(Status.INTERNAL.withDescription("Order operation failed").asRuntimeException());
            return;
        }
        response.onNext(CreatePlanOrderResponse.newBuilder().setOrderId(orderId).build());
        response.onCompleted();
    }

    private static void logFailure(Status status, RuntimeException failure) {
        log.atError().addKeyValue("event", "order_grpc_request_failed").addKeyValue("result", "FAILURE")
                .addKeyValue("grpc_method", "CreatePlanOrder").addKeyValue("grpc_status", status.getCode())
                .addKeyValue("reason", failure.getClass().getSimpleName()).log("Order gRPC request failed.");
    }
}
