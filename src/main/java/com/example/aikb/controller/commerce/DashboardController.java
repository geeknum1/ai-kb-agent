package com.example.aikb.controller.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.mapper.BizAfterSaleMapper;
import com.example.aikb.mapper.BizApprovalTaskMapper;
import com.example.aikb.mapper.BizOrderMapper;
import com.example.aikb.mapper.BizProductMapper;
import com.example.aikb.model.entity.BizAfterSale;
import com.example.aikb.model.entity.BizApprovalTask;
import com.example.aikb.model.entity.BizOrder;
import com.example.aikb.model.entity.BizProduct;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 运营看板：一屏看完单量、金额、待处理售后与审批。 */
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final BizOrderMapper orderMapper;
    private final BizProductMapper productMapper;
    private final BizAfterSaleMapper afterSaleMapper;
    private final BizApprovalTaskMapper approvalMapper;

    @GetMapping("/summary")
    public Result<Map<String, Object>> summary() {
        String tenantId = AuthContext.require().tenantId();
        List<BizOrder> orders = orderMapper.selectList(new LambdaQueryWrapper<BizOrder>()
                .eq(BizOrder::getTenantId, tenantId));
        BigDecimal gmv = orders.stream()
                .filter(o -> !"CANCELLED".equals(o.getStatus()))
                .map(BizOrder::getAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (String s : List.of("NEW", "PAID", "SHIPPED", "COMPLETED", "CANCELLED")) {
            byStatus.put(s, orders.stream().filter(o -> s.equals(o.getStatus())).count());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderTotal", orders.size());
        data.put("gmv", gmv);
        data.put("orderByStatus", byStatus);
        data.put("productOnSale", productMapper.selectCount(new LambdaQueryWrapper<BizProduct>()
                .eq(BizProduct::getTenantId, tenantId).eq(BizProduct::getStatus, "ON_SALE")));
        data.put("afterSalePending", afterSaleMapper.selectCount(new LambdaQueryWrapper<BizAfterSale>()
                .eq(BizAfterSale::getTenantId, tenantId).eq(BizAfterSale::getStatus, "PENDING")));
        data.put("approvalPending", approvalMapper.selectCount(new LambdaQueryWrapper<BizApprovalTask>()
                .eq(BizApprovalTask::getTenantId, tenantId).eq(BizApprovalTask::getStatus, "PENDING")));
        return Result.ok(data);
    }
}