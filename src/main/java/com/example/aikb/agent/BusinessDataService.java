package com.example.aikb.agent;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 演示用业务数据源。真实项目中这里应调用订单/客户/规则服务或数据库。
 */
@Service
public class BusinessDataService {

    private final Map<String, OrderInfo> orders = new LinkedHashMap<>();
    private final Map<String, CustomerInfo> customers = new LinkedHashMap<>();
    private final Map<String, RuleInfo> rules = new LinkedHashMap<>();

    @PostConstruct
    public void init() {
        LocalDate signedFourDaysAgo = LocalDate.now().minusDays(4);
        orders.put("SO20240101001", new OrderInfo("SO20240101001", "east", "待发货",
                new BigDecimal("12800.00"), "张伟", "13800138000", "华东销售部",
                null, "标准设备", "杭州星澜科技有限公司", "无退货"));
        orders.put("SO20240101002", new OrderInfo("SO20240101002", "east", "已完成",
                new BigDecimal("5600.00"), "李娜", "13900139000", "华东销售部",
                signedFourDaysAgo, "标准设备", "杭州星澜科技有限公司", "无退货"));
        orders.put("SO20240101003", new OrderInfo("SO20240101003", "east", "已取消",
                new BigDecimal("990.00"), "王强", "13700137000", "电商运营部",
                null, "生鲜耗材", "杭州星澜科技有限公司", "无退货"));
        orders.put("SO20240202001", new OrderInfo("SO20240202001", "west", "待发货",
                new BigDecimal("8800.00"), "赵敏", "13600136000", "西北销售部",
                null, "标准设备", "西安云拓设备有限公司", "无退货"));

        customers.put("C-10017", new CustomerInfo("C-10017", "张伟", "13800138000",
                "A", new BigDecimal("50000.00"), new BigDecimal("18000.00"), 0, 0,
                "杭州星澜科技有限公司"));
        customers.put("C-10231", new CustomerInfo("C-10231", "李娜", "13900139000",
                "A", new BigDecimal("50000.00"), new BigDecimal("12000.00"), 1, 0,
                "杭州星澜科技有限公司"));
        customers.put("C-10088", new CustomerInfo("C-10088", "王强", "13700137000",
                "B", new BigDecimal("30000.00"), new BigDecimal("26000.00"), 3, 2,
                "杭州星澜科技有限公司"));
        customers.put("C-10042", new CustomerInfo("C-10042", "赵敏", "13600136000",
                "B", new BigDecimal("20000.00"), BigDecimal.ZERO, 0, 0,
                "西安云拓设备有限公司"));

        rules.put("REFUND_7D", new RuleInfo("REFUND_7D", "7 天无理由退货",
                "客户签收后 7 个自然日内，商品不影响二次销售的可申请无理由退货，生鲜与定制商品除外；"
                        + "质量问题不受 7 天限制，但需提供检测照片。"));
        rules.put("CREDIT_LIMIT", new RuleInfo("CREDIT_LIMIT", "客户授信额度",
                "单个客户单笔订单金额不超过 5 万元；超过需区域经理审批，且需核对历史回款记录。"));
        rules.put("INVOICE_RULE", new RuleInfo("INVOICE_RULE", "发票开具规则",
                "订单完成后 30 天内可申请开票，抬头须与合同主体一致；跨月红冲需财务复核。"));
    }

    public Optional<OrderInfo> findOrder(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(orders.get(orderNo.trim().toUpperCase(Locale.ROOT)));
    }

    public Optional<CustomerInfo> findCustomer(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return Optional.empty();
        }
        String normalized = keyword.trim();
        for (CustomerInfo customer : customers.values()) {
            if (customer.customerId().equalsIgnoreCase(normalized)
                    || customer.name().equals(normalized)
                    || customer.phone().equals(normalized)) {
                return Optional.of(customer);
            }
        }
        return Optional.empty();
    }

    public List<RuleInfo> searchRules(String keyword) {        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        String normalized = keyword.trim().toUpperCase(Locale.ROOT);
        List<RuleInfo> matched = new ArrayList<>();
        for (RuleInfo rule : rules.values()) {
            if (rule.code().contains(normalized)
                    || rule.name().contains(keyword.trim())
                    || rule.content().contains(keyword.trim())) {
                matched.add(rule);
            }
        }
        return matched;
    }

    /**
     * 售后建单后回写单据的退货状态，真实系统应由订单服务更新。
     */
    public void markReturnStatus(String orderNo, String status) {
        OrderInfo order = orders.get(orderNo == null ? "" : orderNo.trim().toUpperCase(Locale.ROOT));
        if (order == null) {
            return;
        }
        orders.put(order.orderNo(), new OrderInfo(order.orderNo(), order.tenantId(), order.status(),
                order.amount(), order.customer(), order.phone(), order.department(),
                order.signedAt(), order.category(), order.contractEntity(), status));
    }

    public record OrderInfo(String orderNo, String tenantId, String status, BigDecimal amount,
                            String customer, String phone, String department,
                            LocalDate signedAt, String category, String contractEntity,
                            String returnStatus) {
    }

    public record CustomerInfo(String customerId, String name, String phone, String level,
                               BigDecimal creditLimit, BigDecimal creditUsed,
                               int returnCount12m, int overdueCount12m, String contractEntity) {
    }

    public record RuleInfo(String code, String name, String content) {
    }
}
