package ir.vigoapp.order.api;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String messageFa;

    public ApiException(HttpStatus status, String code, String message, String messageFa) {
        super(message);
        this.status = status;
        this.code = code;
        this.messageFa = messageFa;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String messageFa() {
        return messageFa;
    }
}
