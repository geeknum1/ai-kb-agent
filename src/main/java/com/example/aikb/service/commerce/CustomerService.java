package com.example.aikb.service.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.BizAfterSaleMapper;
import com.example.aikb.mapper.BizCustomerMapper;
import com.example.aikb.mapper.BizOrderMapper;
import com.example.aikb.model.entity.BizAfterSale;
import com.example.aikb.model.entity.BizCustomer;
import com.example.aikb.model.entity.BizOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CustomerService {

    private final BizCustomerMapper customerMapper;
    private final BizOrderMapper orderMapper;
    private final BizAfterSaleMapper afterSaleMapper;

    public List<BizCustomer> list(String tenantId, String keyword) {
        return customerMapper.selectList(new LambdaQueryWrapper<BizCustomer>()
                .eq(BizCustomer::getTenantId, tenantId)
                .and(StringUtils.hasText(keyword), w -> w.like(BizCustomer::getName, keyword)
                        .or().like(BizCustomer::getPhone, keyword))
                .orderByDesc(BizCustomer::getId));
    }

    public BizCustomer require(String tenantId, Long id) {
        BizCustomer c = customerMapper.selectOne(new LambdaQueryWrapper<BizCustomer>()
                .eq(BizCustomer::getTenantId, tenantId).eq(BizCustomer::getId, id));
        if (c == null) {
            throw new BizException(404, "客户不存在：" + id);
        }
        return c;
    }

    public BizCustomer create(String tenantId, BizCustomer customer) {
        customer.setId(null);
        customer.setTenantId(tenantId);
        if (customer.getLevel() == null) {
            customer.setLevel("NORMAL");
        }
        if (customer.getTotalOrders() == null) {
            customer.setTotalOrders(0);
        }
        if (customer.getTotalAmount() == null) {
            customer.setTotalAmount(java.math.BigDecimal.ZERO);
        }
        customerMapper.insert(customer);
        return customer;
    }

    /** 资料维护：只允许改姓名、手机号、等级、标签，累计订单与金额由业务自动汇总。 */
    public BizCustomer update(String tenantId, Long id, BizCustomer patch) {
        BizCustomer current = require(tenantId, id);
        if (StringUtils.hasText(patch.getName())) {
            current.setName(patch.getName().trim());
        }
        if (patch.getPhone() != null) {
            current.setPhone(patch.getPhone().trim());
        }
        if (StringUtils.hasText(patch.getLevel())) {
            current.setLevel(patch.getLevel());
        }
        if (patch.getTags() != null) {
            current.setTags(patch.getTags().trim());
        }
        customerMapper.updateById(current);
        return current;
    }

    /** 客户 360：基本资料 + 最近订单 + 关联售后单。 */
    public java.util.Map<String, Object> profile(String tenantId, Long id) {
        BizCustomer customer = require(tenantId, id);
        List<BizOrder> orders = recentOrders(tenantId, id);
        List<String> orderNos = orders.stream().map(BizOrder::getOrderNo).toList();
        List<BizAfterSale> afterSales = returnsOf(tenantId, orderNos);
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("customer", customer);
        data.put("orders", orders);
        data.put("afterSales", afterSales);
        data.put("orderCount", countOrders(tenantId, id));
        return data;
    }

    /** 按姓名/手机号/编号匹配客户，供 Agent 工具与客服工作台复用。 */
    public BizCustomer findByKeyword(String tenantId, String keyword) {
        if (!StringUtils.hasText(keyword)) {
            throw new BizException(400, "keyword 不能为空");
        }
        if (keyword.chars().allMatch(Character::isDigit)) {
            BizCustomer byId = customerMapper.selectOne(new LambdaQueryWrapper<BizCustomer>()
                    .eq(BizCustomer::getTenantId, tenantId).eq(BizCustomer::getId, Long.valueOf(keyword)));
            if (byId != null) {
                return byId;
            }
        }
        return customerMapper.selectOne(new LambdaQueryWrapper<BizCustomer>()
                .eq(BizCustomer::getTenantId, tenantId)
                .and(w -> w.eq(BizCustomer::getName, keyword).or().eq(BizCustomer::getPhone, keyword)
                        .or().like(BizCustomer::getName, keyword))
                .last("limit 1"));
    }

    public long countOrders(String tenantId, Long customerId) {
        Long n = orderMapper.selectCount(new LambdaQueryWrapper<BizOrder>()
                .eq(BizOrder::getTenantId, tenantId).eq(BizOrder::getCustomerId, customerId));
        return n == null ? 0 : n;
    }

    public List<BizOrder> recentOrders(String tenantId, Long customerId) {
        return orderMapper.selectList(new LambdaQueryWrapper<BizOrder>()
                .eq(BizOrder::getTenantId, tenantId)
                .eq(BizOrder::getCustomerId, customerId)
                .orderByDesc(BizOrder::getCreateTime)
                .last("limit 5"));
    }

    public List<BizAfterSale> returnsOf(String tenantId, List<String> orderNos) {
        if (orderNos.isEmpty()) {
            return List.of();
        }
        return afterSaleMapper.selectList(new LambdaQueryWrapper<BizAfterSale>()
                .eq(BizAfterSale::getTenantId, tenantId)
                .in(BizAfterSale::getOrderNo, orderNos));
    }
}