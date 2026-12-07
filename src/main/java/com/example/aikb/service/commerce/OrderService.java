package com.example.aikb.service.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.BizOrderItemMapper;
import com.example.aikb.mapper.BizOrderMapper;
import com.example.aikb.model.dto.CreateOrderRequest;
import com.example.aikb.model.entity.BizOrder;
import com.example.aikb.model.entity.BizOrderItem;
import com.example.aikb.model.entity.BizProduct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class OrderService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final List<String> STATUSES = List.of("NEW", "PAID", "SHIPPED", "COMPLETED", "CANCELLED");

    private final BizOrderMapper orderMapper;
    private final BizOrderItemMapper itemMapper;
    private final ProductService productService;

    public List<BizOrder> list(String tenantId, String status, String keyword) {
        return orderMapper.selectList(new LambdaQueryWrapper<BizOrder>()
                .eq(BizOrder::getTenantId, tenantId)
                .eq(StringUtils.hasText(status), BizOrder::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w.like(BizOrder::getOrderNo, keyword)
                        .or().like(BizOrder::getCustomerName, keyword))
                .orderByDesc(BizOrder::getCreateTime)
                .last("limit 200"));
    }

    public BizOrder require(String tenantId, String orderNo) {
        BizOrder order = orderMapper.selectOne(new LambdaQueryWrapper<BizOrder>()
                .eq(BizOrder::getTenantId, tenantId).eq(BizOrder::getOrderNo, orderNo));
        if (order == null) {
            throw new BizException(404, "单据不存在：" + orderNo);
        }
        return order;
    }

    public List<BizOrderItem> items(String orderNo) {
        return itemMapper.selectList(new LambdaQueryWrapper<BizOrderItem>()
                .eq(BizOrderItem::getOrderNo, orderNo));
    }

    @Transactional(rollbackFor = Exception.class)
    public BizOrder create(String tenantId, CreateOrderRequest request) {
        BigDecimal amount = BigDecimal.ZERO;
        List<BizOrderItem> items = new ArrayList<>();
        for (CreateOrderRequest.OrderItemRequest it : request.items()) {
            int qty = it.qty() == null ? 1 : it.qty();
            if (qty <= 0) {
                throw new BizException(400, "数量必须大于 0：" + it.sku());
            }
            BizProduct product = productService.getBySku(tenantId, it.sku());
            if (!"ON_SALE".equals(product.getStatus())) {
                throw new BizException(409, "商品已下架：" + it.sku());
            }
            productService.deductStock(tenantId, it.sku(), qty);
            BizOrderItem item = new BizOrderItem();
            item.setSku(product.getSku());
            item.setProductName(product.getName());
            item.setPrice(product.getPrice());
            item.setQty(qty);
            item.setAmount(product.getPrice().multiply(BigDecimal.valueOf(qty)));
            amount = amount.add(item.getAmount());
            items.add(item);
        }
        BizOrder order = new BizOrder();
        order.setOrderNo(nextNo("SO"));
        order.setCustomerId(request.customerId());
        order.setCustomerName(request.customerName());
        order.setAmount(amount);
        order.setStatus("NEW");
        order.setChannel(StringUtils.hasText(request.channel()) ? request.channel() : "手工建单");
        order.setRemark(request.remark());
        order.setTenantId(tenantId);
        orderMapper.insert(order);
        for (BizOrderItem item : items) {
            item.setOrderNo(order.getOrderNo());
            itemMapper.insert(item);
        }
        return order;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizOrder pay(String tenantId, String orderNo) {
        BizOrder order = require(tenantId, orderNo);
        requireStatus(order, "NEW", "PAID");
        order.setStatus("PAID");
        orderMapper.updateById(order);
        return order;
    }

    public BizOrder ship(String tenantId, String orderNo) {
        BizOrder order = require(tenantId, orderNo);
        requireStatus(order, "PAID", "SHIPPED");
        order.setStatus("SHIPPED");
        orderMapper.updateById(order);
        return order;
    }

    public BizOrder complete(String tenantId, String orderNo) {
        BizOrder order = require(tenantId, orderNo);
        requireStatus(order, "SHIPPED", "COMPLETED");
        order.setStatus("COMPLETED");
        orderMapper.updateById(order);
        return order;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizOrder cancel(String tenantId, String orderNo, String operator) {
        BizOrder order = require(tenantId, orderNo);
        requireStatus(order, "NEW", "PAID", "CANCELLED");
        for (BizOrderItem item : items(orderNo)) {
            productService.restoreStock(tenantId, item.getSku(), item.getQty());
        }
        order.setStatus("CANCELLED");
        order.setRemark((order.getRemark() == null ? "" : order.getRemark() + " | ") + "由 " + operator + " 取消");
        orderMapper.updateById(order);
        return order;
    }

    private void requireStatus(BizOrder order, String... allowed) {
        for (String status : allowed) {
            if (status.equals(order.getStatus())) {
                return;
            }
        }
        throw new BizException(409, "单据 " + order.getOrderNo() + " 当前状态 "
                + statusText(order.getStatus()) + "，不允许执行该操作");
    }

    public String statusText(String status) {
        return switch (status == null ? "" : status) {
            case "NEW" -> "待支付";
            case "PAID" -> "已支付";
            case "SHIPPED" -> "已发货";
            case "COMPLETED" -> "已完成";
            case "CANCELLED" -> "已取消";
            default -> status;
        };
    }

    public boolean isKnownStatus(String status) {
        return STATUSES.contains(status);
    }

    private String nextNo(String prefix) {
        return prefix + LocalDateTime.now().format(NO_FMT)
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000));
    }
}