package com.example.aikb.model.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record CreateOrderRequest(Long customerId,
                                 String customerName,
                                 String channel,
                                 String remark,
                                 @NotEmpty @Valid List<OrderItemRequest> items) {

    public record OrderItemRequest(String sku, Integer qty) {
    }
}