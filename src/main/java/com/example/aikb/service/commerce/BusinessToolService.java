package com.example.aikb.service.commerce;

import com.example.aikb.common.BizException;
import com.example.aikb.model.entity.BizAfterSale;
import com.example.aikb.model.entity.BizApprovalTask;
import com.example.aikb.model.entity.BizCustomer;
import com.example.aikb.model.entity.BizOrder;
import com.example.aikb.model.entity.BizOrderItem;
import com.example.aikb.model.entity.BizProduct;
import com.example.aikb.model.entity.BizRule;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Agent 工具的业务实现。AI 服务通过 /internal/tools/{toolName} 回调到这里，
 * 返回值是给人（以及 LLM）看的中文文本，不使用 JSON，避免模型误读结构。
 */
@Service
@RequiredArgsConstructor
public class BusinessToolService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final OrderService orderService;
    private final CustomerService customerService;
    private final RuleService ruleService;
    private final AfterSaleService afterSaleService;
    private final ApprovalService approvalService;
    private final ProductService productService;
    private final PreviewTokenService previewTokenService;

    // ---------------- 只读工具 ----------------

    public String queryOrderStatus(String tenantId, String orderNo) {
        BizOrder order = orderService.require(tenantId, orderNo);
        List<BizOrderItem> items = orderService.items(orderNo);
        String detail = items.stream()
                .map(i -> i.getProductName() + " x" + i.getQty() + "（¥" + i.getAmount() + "）")
                .collect(Collectors.joining("；"));
        String afterSales = afterSaleService.list(tenantId, null).stream()
                .filter(a -> orderNo.equals(a.getOrderNo()))
                .map(a -> a.getAfterSaleNo() + "/" + statusTextOfAfterSale(a.getStatus()))
                .collect(Collectors.joining("，"));
        return "单据 " + orderNo + "：状态 " + orderService.statusText(order.getStatus())
                + "，金额 ¥" + order.getAmount()
                + "，客户 " + order.getCustomerName() + "（编号 " + order.getCustomerId() + "）"
                + "，渠道 " + order.getChannel()
                + "，创建于 " + (order.getCreateTime() == null ? "-" : order.getCreateTime().format(TS))
                + "。明细：" + (detail.isBlank() ? "无" : detail)
                + "。售后记录：" + (afterSales.isBlank() ? "无" : afterSales) + "。";
    }

    public String queryCustomerProfile(String tenantId, String keyword) {
        BizCustomer customer = customerService.findByKeyword(tenantId, keyword);
        if (customer == null) {
            return "未找到客户：" + keyword + "。可改用客户编号或手机号重试。";
        }
        List<BizOrder> orders = customerService.recentOrders(tenantId, customer.getId());
        String orderText = orders.stream()
                .map(o -> o.getOrderNo() + "/" + orderService.statusText(o.getStatus()) + "/¥" + o.getAmount())
                .collect(Collectors.joining("，"));
        List<String> orderNos = orders.stream().map(BizOrder::getOrderNo).toList();
        long returns = customerService.returnsOf(tenantId, orderNos).size();
        return "客户档案：" + customer.getName() + "（编号 " + customer.getId() + "，手机 "
                + (customer.getPhone() == null ? "-" : maskPhone(customer.getPhone())) + "）"
                + "，等级 " + customer.getLevel()
                + "，累计订单 " + customer.getTotalOrders() + " 笔 / 累计消费 ¥" + customer.getTotalAmount()
                + "，标签 " + (customer.getTags() == null ? "-" : customer.getTags())
                + "。近 5 笔单据：" + (orderText.isBlank() ? "无" : orderText)
                + "。近期售后 " + returns + " 笔。";
    }

    public String queryRule(String tenantId, String ruleCode) {
        BizRule rule = ruleService.findByCodeOrKeyword(tenantId, ruleCode);
        if (rule == null) {
            return "未找到规则：" + ruleCode + "。可用编码示例：RETURN_WINDOW、REFUND_TIME、APPROVAL_THRESHOLD。";
        }
        return "规则 " + rule.getRuleCode() + "（" + rule.getTitle() + "）：" + rule.getContent();
    }

    public String queryOrders(String tenantId, String status, String keyword, Integer limit) {
        int size = limit == null || limit <= 0 ? 10 : Math.min(limit, 50);
        List<BizOrder> orders = orderService.list(tenantId,
                StringUtils.hasText(status) ? status : null,
                StringUtils.hasText(keyword) ? keyword : null);
        if (orders.isEmpty()) {
            return "没有符合条件的单据（状态：" + (StringUtils.hasText(status) ? status : "全部")
                    + "，关键词：" + (StringUtils.hasText(keyword) ? keyword : "无") + "）。";
        }
        String lines = orders.stream().limit(size)
                .map(o -> o.getOrderNo() + " | " + o.getCustomerName() + " | ¥" + o.getAmount()
                        + " | " + orderService.statusText(o.getStatus()) + " | "
                        + (o.getCreateTime() == null ? "-" : o.getCreateTime().format(TS)))
                .collect(Collectors.joining("\n"));
        return "共 " + orders.size() + " 笔单据，展示前 " + Math.min(size, orders.size()) + " 笔"
                + "（格式：单号 | 客户 | 金额 | 状态 | 创建时间）：\n" + lines
                + "\n如需明细，请用 queryOrderStatus 按单号查询。";
    }

    public String queryPendingTasks(String tenantId) {
        List<BizOrder> waitingPay = orderService.list(tenantId, "NEW", null);
        List<BizOrder> waitingShip = orderService.list(tenantId, "PAID", null);
        List<BizAfterSale> pendingAfterSales = afterSaleService.list(tenantId, "PENDING");
        List<BizApprovalTask> pendingApprovals = approvalService.list(tenantId, "PENDING");
        StringBuilder sb = new StringBuilder("当前待办：");
        sb.append("\n待支付单据 ").append(waitingPay.size()).append(" 笔");
        if (!waitingPay.isEmpty()) {
            sb.append("（").append(waitingPay.stream().limit(5).map(BizOrder::getOrderNo)
                    .collect(Collectors.joining("、"))).append("）");
        }
        sb.append("\n待发货单据 ").append(waitingShip.size()).append(" 笔");
        if (!waitingShip.isEmpty()) {
            sb.append("（").append(waitingShip.stream().limit(5).map(BizOrder::getOrderNo)
                    .collect(Collectors.joining("、"))).append("）");
        }
        sb.append("\n待审批售后 ").append(pendingAfterSales.size()).append(" 笔");
        if (!pendingAfterSales.isEmpty()) {
            sb.append("（").append(pendingAfterSales.stream().limit(5)
                    .map(a -> a.getAfterSaleNo() + "/" + a.getOrderNo())
                    .collect(Collectors.joining("、"))).append("）");
        }
        sb.append("\n待审批任务 ").append(pendingApprovals.size()).append(" 个");
        if (!pendingApprovals.isEmpty()) {
            sb.append("（").append(pendingApprovals.stream().limit(5)
                    .map(a -> a.getTaskNo() + "/" + a.getBizNo() + "/¥" + a.getAmount())
                    .collect(Collectors.joining("、"))).append("）");
        }
        sb.append("\n可继续用 queryOrderStatus 查单据、evaluateReturn 评估退货。");
        return sb.toString();
    }

    public String evaluateReturn(String tenantId, String orderNo, String reason, String items) {
        BizOrder order = orderService.require(tenantId, orderNo);
        LocalDateTime base = order.getUpdateTime() == null ? order.getCreateTime() : order.getUpdateTime();
        long days = base == null ? 0 : ChronoUnit.DAYS.between(base, LocalDateTime.now());
        String status = order.getStatus();
        boolean afterPaid = List.of("PAID", "SHIPPED", "COMPLETED").contains(status);
        boolean withinWindow = days <= 7;
        boolean qualityIssue = StringUtils.hasText(reason)
                && List.of("质量", "破损", "损坏", "故障", "异响", "漏", "过期", "错发")
                .stream().anyMatch(reason::contains);
        boolean highAmount = order.getAmount() != null
                && order.getAmount().compareTo(ApprovalService.APPROVAL_THRESHOLD) >= 0;

        boolean eligible;
        boolean requiresApproval;
        String basis;
        if (!afterPaid) {
            eligible = false;
            requiresApproval = false;
            basis = "单据状态为" + orderService.statusText(status) + "，未支付或已取消的单据不支持售后";
        } else if (withinWindow && !qualityIssue) {
            eligible = true;
            requiresApproval = highAmount;
            basis = "签收/更新至今 " + days + " 天，在 7 天无理由窗口内，符合 RETURN_WINDOW";
        } else if (withinWindow) {
            eligible = true;
            requiresApproval = true;
            basis = "在 7 天窗口内但属于质量问题（" + reason + "），需人工确认";
        } else if (qualityIssue) {
            eligible = true;
            requiresApproval = true;
            basis = "已超过 7 天无理由窗口（" + days + " 天），但属于质量问题，需审批后处理";
        } else {
            eligible = false;
            requiresApproval = false;
            basis = "已超过 7 天无理由窗口（" + days + " 天），且非质量问题，不符合 RETURN_WINDOW";
        }
        if (requiresApproval && highAmount) {
            basis = basis + "；金额 ¥" + order.getAmount() + " 达到审批阈值 "
                    + ApprovalService.APPROVAL_THRESHOLD + " 元，符合 APPROVAL_THRESHOLD";
        }
        return "评估结论：eligible=" + eligible + "，requiresApproval=" + requiresApproval
                + "。单据 " + orderNo + "，金额 ¥" + order.getAmount()
                + "，退货原因 " + (reason == null ? "-" : reason)
                + "，退货明细 " + (items == null ? "-" : items)
                + "。依据：" + basis + "。";
    }

    /** 库存/在售状态：给客服与运营回答「还有货吗、哪些要补货」。 */
    public String queryInventory(String tenantId, String keyword, String status) {
        List<BizProduct> products = productService.list(tenantId,
                StringUtils.hasText(keyword) ? keyword : null,
                StringUtils.hasText(status) ? status : null);
        if (products.isEmpty()) {
            return "没有符合条件的商品（关键词：" + (StringUtils.hasText(keyword) ? keyword : "无")
                    + "，状态：" + (StringUtils.hasText(status) ? statusTextOfProduct(status) : "全部") + "）。";
        }
        long onSale = products.stream().filter(p -> "ON_SALE".equals(p.getStatus())).count();
        long outOfStock = products.stream()
                .filter(p -> "ON_SALE".equals(p.getStatus()) && (p.getStock() == null || p.getStock() <= 0)).count();
        long lowStock = products.stream()
                .filter(p -> p.getStock() != null && p.getStock() > 0 && p.getStock() <= 10).count();
        String lines = products.stream().limit(20)
                .map(p -> p.getSku() + " | " + p.getName() + " | " + (p.getCategory() == null ? "-" : p.getCategory())
                        + " | ¥" + p.getPrice() + " | 库存 " + (p.getStock() == null ? 0 : p.getStock())
                        + " | " + statusTextOfProduct(p.getStatus()))
                .collect(Collectors.joining("\n"));
        return "共 " + products.size() + " 个商品，在售 " + onSale + " 个，缺货 " + outOfStock
                + " 个，低库存（≤10 件）" + lowStock + " 个。明细（SKU | 名称 | 类目 | 售价 | 库存 | 状态）：\n"
                + lines + "\n补货口径：在售且库存为 0 计为缺货，1–10 件计为低库存；下架商品不计入缺货。";
    }

    /** 审批任务：按任务号查详情，不传任务号则看待审批池。 */
    public String queryApprovalTask(String tenantId, String taskNo, String status) {
        if (StringUtils.hasText(taskNo)) {
            BizApprovalTask task = approvalService.require(tenantId, taskNo.trim().toUpperCase());
            return "审批任务 " + task.getTaskNo() + "：类型 " + task.getBizType()
                    + "，业务单号 " + task.getBizNo() + "，金额 ¥" + task.getAmount()
                    + "，状态 " + statusTextOfApproval(task.getStatus())
                    + "，原因 " + (task.getReason() == null ? "-" : task.getReason())
                    + "，审批人 " + (task.getApprover() == null ? "-" : task.getApprover())
                    + "，备注 " + (task.getRemark() == null ? "-" : task.getRemark())
                    + "，创建于 " + (task.getCreateTime() == null ? "-" : task.getCreateTime().format(TS)) + "。";
        }
        List<BizApprovalTask> tasks = approvalService.list(tenantId, StringUtils.hasText(status) ? status : null);
        if (tasks.isEmpty()) {
            return "没有符合条件的审批任务（状态：" + (StringUtils.hasText(status) ? statusTextOfApproval(status) : "全部")
                    + "）。";
        }
        long pending = tasks.stream().filter(t -> "PENDING".equals(t.getStatus())).count();
        String lines = tasks.stream().limit(10)
                .map(t -> t.getTaskNo() + " | " + t.getBizNo() + " | ¥" + t.getAmount()
                        + " | " + statusTextOfApproval(t.getStatus()) + " | " + (t.getReason() == null ? "-" : t.getReason()))
                .collect(Collectors.joining("\n"));
        return "共 " + tasks.size() + " 个审批任务，其中待审批 " + pending + " 个。明细（任务号 | 业务单号 | 金额 | 状态 | 原因）：\n"
                + lines + "\n可用任务号查询单个任务的审批人与备注。";
    }

    // ---------------- 写操作（先预览后确认） ----------------
    public String createApprovalTask(String tenantId, String operator, String bizNo, BigDecimal amount,
                                     String reason, boolean confirm, String previewToken) {
        String payload = payload(norm(bizNo),
                amount == null ? null : amount.stripTrailingZeros().toPlainString(),
                norm(reason));
        if (!confirm) {
            String token = previewTokenService.issue("createApprovalTask", payload, tenantId, operator);
            return "【待确认】将为单据 " + bizNo + " 创建售后审批任务：金额 ¥" + amount
                    + "，原因 " + reason + "。确认无误后请以 confirm=true 携带 previewToken 再次调用。"
                    + "previewToken=" + token;
        }
        previewTokenService.verify(previewToken, "createApprovalTask", payload, tenantId, operator);
        BizOrder order = orderService.require(tenantId, bizNo);
        BizApprovalTask task = approvalService.create(tenantId, "AFTER_SALE", bizNo,
                amount == null ? order.getAmount() : amount, reason, operator);
        return "已创建审批任务 " + task.getTaskNo() + "：单据 " + bizNo + "，金额 ¥" + task.getAmount()
                + "，状态 " + statusTextOfApproval(task.getStatus()) + "。后续可用该任务号发起退货。";
    }

    public String createReturnRequest(String tenantId, String operator, String orderNo, String reason,
                                      String items, Integer evidenceCount, String approvalTaskNo,
                                      boolean confirm, String previewToken) {
        // 签名只覆盖风险参数（单号/原因/件数/凭证），approvalTaskNo 是流程引用，允许预览后再补填
        String payload = payload(norm(orderNo), norm(reason), norm(items),
                evidenceCount == null ? "0" : String.valueOf(evidenceCount));
        if (!confirm) {
            String token = previewTokenService.issue("createReturnRequest", payload, tenantId, operator);
            return "【待确认】将为单据 " + orderNo + " 创建退货单：原因 " + reason
                    + "，明细 " + items + "，凭证 " + (evidenceCount == null ? 0 : evidenceCount) + " 张"
                    + (StringUtils.hasText(approvalTaskNo) ? "，关联审批任务 " + approvalTaskNo : "")
                    + "。确认无误后请以 confirm=true 携带 previewToken 再次调用。"
                    + "previewToken=" + token;
        }
        previewTokenService.verify(previewToken, "createReturnRequest", payload, tenantId, operator);
        BizOrder order = orderService.require(tenantId, orderNo);
        if (order.getAmount() != null
                && order.getAmount().compareTo(ApprovalService.APPROVAL_THRESHOLD) >= 0
                && !StringUtils.hasText(approvalTaskNo)) {
            throw new BizException(409, "单据金额 ¥" + order.getAmount() + " 达到审批阈值，必须先创建审批任务并传入 approvalTaskNo");
        }
        BizAfterSale as = afterSaleService.create(tenantId, orderNo, "RETURN", reason, items, evidenceCount, approvalTaskNo);
        return "已创建退货单 " + as.getAfterSaleNo() + "：单据 " + orderNo + "，金额 ¥" + as.getAmount()
                + "，状态 " + statusTextOfAfterSale(as.getStatus())
                + "。审批通过后 " + "按 REFUND_TIME 规则 3 个工作日内原路退款。";
    }

    // ---------------- 内部 ----------------

    /** 预览与确认两次调用的入参做同样归一化，避免大小写/空白差异导致令牌校验失败。 */
    private String norm(String value) {
        return value == null ? null : value.trim().toUpperCase();
    }

    private String payload(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(parts[i] == null ? "" : parts[i]);
        }
        return sb.toString();
    }

    private String maskPhone(String phone) {
        return phone.length() >= 7 ? phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4) : phone;
    }

    public String statusTextOfAfterSale(String status) {
        return switch (status == null ? "" : status) {
            case "PENDING" -> "待审批";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            default -> status;
        };
    }

    public String statusTextOfApproval(String status) {
        return switch (status == null ? "" : status) {
            case "PENDING" -> "待审批";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            default -> status;
        };
    }

    public String statusTextOfProduct(String status) {
        return switch (status == null ? "" : status) {
            case "ON_SALE" -> "在售";
            case "OFF_SALE" -> "已下架";
            default -> status;
        };
    }
}