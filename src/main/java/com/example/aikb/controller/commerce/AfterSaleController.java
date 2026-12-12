package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizAfterSale;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.commerce.AfterSaleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/after-sale")
@RequiredArgsConstructor
public class AfterSaleController {

    private final AfterSaleService afterSaleService;
    private final AuditService auditService;

    public record CreateRequest(String orderNo, String type, String reason, String items,
                                Integer evidenceCount, String approvalTaskNo) {
    }

    @GetMapping
    public Result<List<BizAfterSale>> list(@RequestParam(value = "status", required = false) String status) {
        return Result.ok(afterSaleService.list(tenant(), status));
    }

    @GetMapping("/{afterSaleNo}")
    public Result<BizAfterSale> detail(@PathVariable("afterSaleNo") String afterSaleNo) {
        return Result.ok(afterSaleService.require(tenant(), afterSaleNo));
    }

    @PostMapping
    public Result<BizAfterSale> create(@RequestBody CreateRequest request) {
        BizAfterSale created = afterSaleService.create(tenant(), request.orderNo(), request.type(),
                request.reason(), request.items(), request.evidenceCount(), request.approvalTaskNo());
        auditService.record(AuditService.AFTER_SALE_CREATE, created.getAfterSaleNo(),
                "针对订单 " + request.orderNo() + " 发起售后，类型=" + request.type()
                        + "，金额=" + created.getAmount(), true);
        return Result.ok(created);
    }

    @PostMapping("/{afterSaleNo}/approve")
    public Result<BizAfterSale> approve(@PathVariable("afterSaleNo") String afterSaleNo) {
        BizAfterSale approved = afterSaleService.approve(tenant(), afterSaleNo,
                AuthContext.require().username());
        auditService.record(AuditService.AFTER_SALE_APPROVE, afterSaleNo, "同意售后并退款", true);
        return Result.ok(approved);
    }

    @PostMapping("/{afterSaleNo}/reject")
    public Result<BizAfterSale> reject(@PathVariable("afterSaleNo") String afterSaleNo,
                                       @RequestParam(value = "reason", required = false) String reason) {
        BizAfterSale rejected = afterSaleService.reject(tenant(), afterSaleNo,
                AuthContext.require().username(), reason == null ? "无" : reason);
        auditService.record(AuditService.AFTER_SALE_REJECT, afterSaleNo,
                "驳回售后，原因=" + (reason == null ? "无" : reason), true);
        return Result.ok(rejected);
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}
