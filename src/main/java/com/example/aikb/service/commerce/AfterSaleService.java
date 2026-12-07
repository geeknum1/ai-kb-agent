package com.example.aikb.service.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.BizAfterSaleMapper;
import com.example.aikb.model.entity.BizAfterSale;
import com.example.aikb.model.entity.BizOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class AfterSaleService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final BizAfterSaleMapper afterSaleMapper;
    private final OrderService orderService;
    private final ApprovalService approvalService;

    public List<BizAfterSale> list(String tenantId, String status) {
        return afterSaleMapper.selectList(new LambdaQueryWrapper<BizAfterSale>()
                .eq(BizAfterSale::getTenantId, tenantId)
                .eq(StringUtils.hasText(status), BizAfterSale::getStatus, status)
                .orderByDesc(BizAfterSale::getCreateTime)
                .last("limit 200"));
    }

    public BizAfterSale require(String tenantId, String afterSaleNo) {
        BizAfterSale as = afterSaleMapper.selectOne(new LambdaQueryWrapper<BizAfterSale>()
                .eq(BizAfterSale::getTenantId, tenantId)
                .eq(BizAfterSale::getAfterSaleNo, afterSaleNo));
        if (as == null) {
            throw new BizException(404, "售后单不存在：" + afterSaleNo);
        }
        return as;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizAfterSale create(String tenantId, String orderNo, String type, String reason, String items,
                               Integer evidenceCount, String approvalTaskNo) {
        BizOrder order = orderService.require(tenantId, orderNo);
        if (!List.of("PAID", "SHIPPED", "COMPLETED").contains(order.getStatus())) {
            throw new BizException(409, "单据当前状态为 " + orderService.statusText(order.getStatus()) + "，不能发起售后");
        }
        if (StringUtils.hasText(approvalTaskNo)) {
            approvalService.require(tenantId, approvalTaskNo);
        }
        BizAfterSale as = new BizAfterSale();
        as.setAfterSaleNo("AS" + LocalDateTime.now().format(NO_FMT)
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000)));
        as.setOrderNo(orderNo);
        as.setType(StringUtils.hasText(type) ? type : "RETURN");
        as.setReason(reason);
        as.setItems(items);
        as.setStatus("PENDING");
        as.setEvidenceCount(evidenceCount == null ? 0 : evidenceCount);
        as.setApprovalTaskNo(approvalTaskNo);
        as.setAmount(order.getAmount());
        as.setTenantId(tenantId);
        afterSaleMapper.insert(as);
        return as;
    }

    public BizAfterSale approve(String tenantId, String afterSaleNo, String operator) {
        BizAfterSale as = require(tenantId, afterSaleNo);
        if (!"PENDING".equals(as.getStatus())) {
            throw new BizException(409, "售后单当前状态为 " + as.getStatus() + "，不能重复处理");
        }
        as.setStatus("APPROVED");
        afterSaleMapper.updateById(as);
        return as;
    }

    public BizAfterSale reject(String tenantId, String afterSaleNo, String operator, String reason) {
        BizAfterSale as = require(tenantId, afterSaleNo);
        if (!"PENDING".equals(as.getStatus())) {
            throw new BizException(409, "售后单当前状态为 " + as.getStatus() + "，不能重复处理");
        }
        as.setStatus("REJECTED");
        as.setReason((as.getReason() == null ? "" : as.getReason() + " | ") + "驳回：" + reason);
        afterSaleMapper.updateById(as);
        return as;
    }
}