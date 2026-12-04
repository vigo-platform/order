package ir.vigoapp.order.service;

public final class OrderFailure extends RuntimeException {
    public enum Reason {
        INVALID_ARGUMENT, UNSUPPORTED_CURRENCY, CONFLICT
    }

    private final Reason reason;

    public OrderFailure(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
