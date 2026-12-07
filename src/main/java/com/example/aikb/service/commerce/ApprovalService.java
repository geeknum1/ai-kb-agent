package com.example.aikb.service.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.BizAfterSaleMapper;
import com.example.aikb.mapper.BizApprovalTaskMapper;
import com.example.aikb.model.entity.BizAfterSale;
import com.example.aikb.model.entity.BizApprovalTask;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class ApprovalService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** 与 biz_rule.APPROVAL_THRESHOLD 保持一致：>= 500 元需二级审批 */
    public static final BigDecimal APPROVAL_THRESHOLD = new BigDecimal("500");

    private final BizApprovalTaskMapper approvalMapper;
    private final BizAfterSaleMapper afterSaleMapper;

    public List<BizApprovalTask> list(String tenantId, String status) {
        return approvalMapper.selectList(new LambdaQueryWrapper<BizApprovalTask>()
                .eq(BizApprovalTask::getTenantId, tenantId)
                .eq(StringUtils.hasText(status), BizApprovalTask::getStatus, status)
                .orderByDesc(BizApprovalTask::getCreateTime)
                .last("limit 200"));
    }

    public BizApprovalTask require(String tenantId, String taskNo) {
        BizApprovalTask task = approvalMapper.selectOne(new LambdaQueryWrapper<BizApprovalTask>()
                .eq(BizApprovalTask::getTenantId, tenantId)
                .eq(BizApprovalTask::getTaskNo, taskNo));
        if (task == null) {
            throw new BizException(404, "审批任务不存在：" + taskNo);
        }
        return task;
    }

    public BizApprovalTask create(String tenantId, String bizType, String bizNo, BigDecimal amount,
                                  String reason, String approver) {
        BizApprovalTask task = new BizApprovalTask();
        task.setTaskNo("AP" + LocalDateTime.now().format(NO_FMT)
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000)));
        task.setBizType(StringUtils.hasText(bizType) ? bizType : "AFTER_SALE");
        task.setBizNo(bizNo);
        task.setAmount(amount == null ? BigDecimal.ZERO : amount);
        task.setReason(reason);
        task.setStatus("PENDING");
        task.setApprover(approver);
        task.setTenantId(tenantId);
        approvalMapper.insert(task);
        return task;
    }

    public BizApprovalTask approve(String tenantId, String taskNo, String operator, String remark) {
        BizApprovalTask task = require(tenantId, taskNo);
        if (!"PENDING".equals(task.getStatus())) {
            throw new BizException(409, "审批任务当前状态为 " + task.getStatus() + "，不能重复处理");
        }
        task.setStatus("APPROVED");
        task.setApprover(operator);
        task.setRemark(remark);
        approvalMapper.updateById(task);
        syncAfterSale(tenantId, taskNo, "APPROVED");
        return task;
    }

    public BizApprovalTask reject(String tenantId, String taskNo, String operator, String remark) {
        BizApprovalTask task = require(tenantId, taskNo);
        if (!"PENDING".equals(task.getStatus())) {
            throw new BizException(409, "审批任务当前状态为 " + task.getStatus() + "，不能重复处理");
        }
        task.setStatus("REJECTED");
        task.setApprover(operator);
        task.setRemark(remark);
        approvalMapper.updateById(task);
        syncAfterSale(tenantId, taskNo, "REJECTED");
        return task;
    }

    /** 审批结论联动售后单：审批过了售后单才能进退款，驳回则售后单同步驳回。 */
    private void syncAfterSale(String tenantId, String taskNo, String status) {
        List<BizAfterSale> links = afterSaleMapper.selectList(new LambdaQueryWrapper<BizAfterSale>()
                .eq(BizAfterSale::getTenantId, tenantId)
                .eq(BizAfterSale::getApprovalTaskNo, taskNo)
                .eq(BizAfterSale::getStatus, "PENDING"));
        for (BizAfterSale afterSale : links) {
            afterSale.setStatus(status);
            afterSaleMapper.updateById(afterSale);
        }
    }
}