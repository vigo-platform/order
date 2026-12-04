package ir.vigoapp.order.dto;

import org.springframework.data.domain.Page;

import java.util.List;

public record OrderPage(List<OrderDetails> items, int page, int size, long totalElements, int totalPages) {
    public static OrderPage from(Page<OrderDetails> orders) {
        return new OrderPage(orders.getContent(), orders.getNumber(), orders.getSize(),
                orders.getTotalElements(), orders.getTotalPages());
    }
}
