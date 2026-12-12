package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizApprovalTask;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.commerce.ApprovalService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/approval")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalService approvalService;
    private final AuditService auditService;

    public record CreateRequest(String bizType, String bizNo, BigDecimal amount, String reason) {
    }

    @GetMapping
    public Result<List<BizApprovalTask>> list(@RequestParam(value = "status", required = false) String status) {
        return Result.ok(approvalService.list(tenant(), status));
    }

    @GetMapping("/{taskNo}")
    public Result<BizApprovalTask> detail(@PathVariable("taskNo") String taskNo) {
        return Result.ok(approvalService.require(tenant(), taskNo));
    }

    @PostMapping
    public Result<BizApprovalTask> create(@RequestBody CreateRequest request) {
        BizApprovalTask task = approvalService.create(tenant(), request.bizType(), request.bizNo(),
                request.amount(), request.reason(), AuthContext.require().username());
        auditService.record(AuditService.APPROVAL_CREATE, task.getTaskNo(),
                "提交审批，" + request.bizType() + "=" + request.bizNo() + "，金额=" + request.amount(), true);
        return Result.ok(task);
    }

    @PostMapping("/{taskNo}/approve")
    public Result<BizApprovalTask> approve(@PathVariable("taskNo") String taskNo,
                                           @RequestParam(value = "remark", required = false) String remark) {
        BizApprovalTask task = approvalService.approve(tenant(), taskNo,
                AuthContext.require().username(), remark);
        auditService.record(AuditService.APPROVAL_APPROVE, taskNo,
                "审批通过，备注=" + (remark == null ? "无" : remark), true);
        return Result.ok(task);
    }

    @PostMapping("/{taskNo}/reject")
    public Result<BizApprovalTask> reject(@PathVariable("taskNo") String taskNo,
                                          @RequestParam(value = "remark", required = false) String remark) {
        BizApprovalTask task = approvalService.reject(tenant(), taskNo,
                AuthContext.require().username(), remark);
        auditService.record(AuditService.APPROVAL_REJECT, taskNo,
                "审批驳回，备注=" + (remark == null ? "无" : remark), true);
        return Result.ok(task);
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}
