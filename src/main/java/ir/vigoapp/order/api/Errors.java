package ir.vigoapp.order.api;

import ir.vigoapp.order.dto.Envelope;
import ir.vigoapp.order.dto.FieldIssue;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class Errors {
    private static final Logger log = LoggerFactory.getLogger(Errors.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Envelope<Void>> api(ApiException error, HttpServletRequest request) {
        if (error.status() == HttpStatus.FORBIDDEN || error.status() == HttpStatus.CONFLICT) {
            log.atWarn().addKeyValue("event", "order_request_rejected").addKeyValue("result", "REJECTED")
                    .addKeyValue("status", error.status().value()).addKeyValue("error_code", error.code())
                    .addKeyValue("http_method", request.getMethod())
                    .addKeyValue("path", request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))
                    .log("Order API request rejected by policy.");
        }
        return ResponseEntity.status(error.status())
                .body(Envelope.error(error.code(), error.getMessage(), error.messageFa(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> validation(MethodArgumentNotValidException error) {
        var issues = error.getBindingResult().getFieldErrors().stream()
                .map(field -> new FieldIssue(field.getField(), "INVALID_FORMAT", "Invalid field value", "مقدار فیلد نامعتبر است"))
                .toList();
        return ResponseEntity.badRequest().body(Envelope.error("VALIDATION_FAILED", "Validation failed", "اعتبارسنجی ناموفق بود", issues));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class, ConstraintViolationException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Envelope<Void>> badRequest() {
        return ResponseEntity.badRequest()
                .body(Envelope.error("VALIDATION_FAILED", "Invalid request", "درخواست نامعتبر است", null));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Envelope<Void>> conflict(HttpServletRequest request) {
        log.atWarn().addKeyValue("event", "order_request_conflict").addKeyValue("result", "FAILURE")
                .addKeyValue("status", 409).addKeyValue("error_code", "INVALID_STATE")
                .addKeyValue("http_method", request.getMethod())
                .addKeyValue("path", request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))
                .log("Order API request conflicted with stored data.");
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Envelope.error("INVALID_STATE",
                "Operation conflicts with current state", "عملیات با وضعیت فعلی سازگار نیست", null));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Envelope<Void>> missing() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Envelope.error("NOT_FOUND", "Resource not found", "منبع یافت نشد", null));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Envelope<Void>> method(HttpRequestMethodNotSupportedException error) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).headers(error.getHeaders())
                .body(Envelope.error("METHOD_NOT_ALLOWED", "Method not allowed", "روش مجاز نیست", null));
    }

    @ExceptionHandler(AccessDeniedException.class)
    void denied(AccessDeniedException error) {
        throw error;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Envelope<Void>> unexpected(Exception error, HttpServletRequest request) {
        var event = log.atError().addKeyValue("event", "order_request_failed").addKeyValue("result", "FAILURE")
                .addKeyValue("status", 500).addKeyValue("error_code", "INTERNAL_SERVER_ERROR")
                .addKeyValue("reason", error.getClass().getSimpleName()).addKeyValue("http_method", request.getMethod())
                .addKeyValue("path", request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        if (request.getUserPrincipal() != null) {
            event.addKeyValue("actor_user_id", request.getUserPrincipal().getName());
        }
        event.log("Order API request could not be completed.");
        return ResponseEntity.internalServerError()
                .body(Envelope.error("INTERNAL_SERVER_ERROR", "Internal server error", "خطای داخلی سرور", null));
    }
}
