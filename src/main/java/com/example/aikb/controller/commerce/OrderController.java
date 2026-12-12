package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.dto.CreateOrderRequest;
import com.example.aikb.model.entity.BizOrder;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.commerce.OrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final AuditService auditService;

    @GetMapping
    public Result<List<BizOrder>> list(@RequestParam(value = "status", required = false) String status,
                                       @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(orderService.list(tenant(), status, keyword));
    }

    @GetMapping("/{orderNo}")
    public Result<Map<String, Object>> detail(@PathVariable("orderNo") String orderNo) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("order", orderService.require(tenant(), orderNo));
        detail.put("items", orderService.items(orderNo));
        return Result.ok(detail);
    }

    @PostMapping
    public Result<BizOrder> create(@Valid @RequestBody CreateOrderRequest request) {
        BizOrder order = orderService.create(tenant(), request);
        auditService.record(AuditService.ORDER_CREATE, order.getOrderNo(),
                "创建订单，金额=" + order.getAmount(), true);
        return Result.ok(order);
    }

    @PostMapping("/{orderNo}/pay")
    public Result<BizOrder> pay(@PathVariable("orderNo") String orderNo) {
        BizOrder order = orderService.pay(tenant(), orderNo);
        auditService.record(AuditService.ORDER_PAY, orderNo, "支付订单", true);
        return Result.ok(order);
    }

    @PostMapping("/{orderNo}/ship")
    public Result<BizOrder> ship(@PathVariable("orderNo") String orderNo) {
        BizOrder order = orderService.ship(tenant(), orderNo);
        auditService.record(AuditService.ORDER_SHIP, orderNo, "订单发货", true);
        return Result.ok(order);
    }

    @PostMapping("/{orderNo}/complete")
    public Result<BizOrder> complete(@PathVariable("orderNo") String orderNo) {
        BizOrder order = orderService.complete(tenant(), orderNo);
        auditService.record(AuditService.ORDER_COMPLETE, orderNo, "订单完成", true);
        return Result.ok(order);
    }

    @PostMapping("/{orderNo}/cancel")
    public Result<BizOrder> cancel(@PathVariable("orderNo") String orderNo) {
        String operator = AuthContext.require().username();
        BizOrder order = orderService.cancel(tenant(), orderNo, operator);
        auditService.record(AuditService.ORDER_CANCEL, orderNo, "取消订单，操作人=" + operator, true);
        return Result.ok(order);
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}
