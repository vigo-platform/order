package ir.vigoapp.order.dto;

import java.time.Instant;

public record Envelope<T>(boolean success, String code, String message, String messageFa, T data, Instant timestamp) {
    public static <T> Envelope<T> ok(T data) {
        return new Envelope<>(true, "SUCCESS", "Operation successful", "عملیات موفق بود", data, Instant.now());
    }

    public static <T> Envelope<T> error(String code, String message, String messageFa, T data) {
        return new Envelope<>(false, code, message, messageFa, data, Instant.now());
    }
}
