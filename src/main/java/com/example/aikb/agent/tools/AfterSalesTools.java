package com.example.aikb.agent.tools;

import com.example.aikb.agent.AgentContext;
import com.example.aikb.agent.AgentContextHolder;
import com.example.aikb.agent.AfterSalesService;
import com.example.aikb.agent.BusinessDataService;
import com.example.aikb.agent.ToolSupport;
import com.example.aikb.common.BizException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 售后退货工具：资格评估（只读）→ 审批任务（写）→ 退货单（写）。
 * 写工具必须显式传入 confirm=true 才落库，否则只返回预览。
 */
@Component
@RequiredArgsConstructor
public class AfterSalesTools {

    private final BusinessDataService businessDataService;
    private final AfterSalesService afterSalesService;
    private final ToolSupport toolSupport;
    private final ObjectMapper objectMapper;

    @Tool("评估单据是否可以退货。根据签收时间、商品类目、退货原因、单据金额给出确定性结论，"
            + "返回 eligible（是否符合）、requiresApproval（是否需审批）、requiredEvidence（所需证据）、"
            + "message（结论说明）与 ruleBasis（规则依据）。必须先调用本工具再决定是否建单")
    public String evaluateReturn(@P("单据编号，例如 SO20240101002") String orderNo,
                                 @P("退货原因，取值：QUALITY 质量问题 / NO_REASON 7 天无理由 / OTHER 其他") String reason,
                                 @P("退货商品件数") int items) {
        return toolSupport.run("evaluateReturn", orderNo + "|" + reason + "|" + items, () -> {
            BusinessDataService.OrderInfo order = requireOrder(orderNo);
            AfterSalesService.ReturnEvaluation evaluation = afterSalesService.evaluate(order, reason, items);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("orderNo", order.orderNo());
            data.put("status", order.status());
            data.put("amount", order.amount());
            data.put("signedAt", order.signedAt());
            data.put("eligible", evaluation.eligible());
            data.put("duplicated", evaluation.duplicated());
            data.put("requiresApproval", evaluation.requiresApproval());
            data.put("windowDays", evaluation.windowDays());
            data.put("reasonCode", evaluation.reasonCode());
            data.put("reasonLabel", evaluation.reasonLabel());
            data.put("requiredEvidence", evaluation.requiredEvidence());
            data.put("existingReturnNo", evaluation.existingReturnNo());
            data.put("message", evaluation.message());
            data.put("ruleBasis", evaluation.ruleBasis());
            return json(data);
        });
    }

    @Tool("创建售后审批任务（写操作）。适用于 evaluateReturn 返回 requiresApproval=true 的场景。"
            + "只有用户明确授权办理时才传 confirm=true；confirm=false 时仅返回预览，不产生任何数据")
    public String createApprovalTask(@P("业务单号，售后场景传退货单据编号") String bizNo,
                                     @P("单据金额，单位元") String amount,
                                     @P("退货原因，取值同 evaluateReturn") String reason,
                                     @P("用户是否已明确授权执行，true 才真正创建审批任务") boolean confirm) {
        return toolSupport.run("createApprovalTask", bizNo + "|" + amount + "|" + confirm, () -> {
            BusinessDataService.OrderInfo order = requireOrder(bizNo);
            BigDecimal orderAmount = parseAmount(amount, order.amount());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("action", "createApprovalTask");
            data.put("bizNo", order.orderNo());
            data.put("amount", orderAmount);
            boolean specialReason = "OTHER".equals(AfterSalesService.normalizeReason(reason));
            data.put("approver", orderAmount.compareTo(new BigDecimal("5000")) > 0 || specialReason
                    ? "区域售后主管" : "客服主管");
            if (!confirm) {
                data.put("executed", false);
                data.put("preview", true);
                data.put("message", "审批任务预览，尚未创建；请用户确认后再以 confirm=true 调用");
                return json(data);
            }
            AfterSalesService.ApprovalTask task = afterSalesService.createApproval(
                    currentTenant(), order.orderNo(), orderAmount, reason);
            data.put("executed", true);
            data.put("preview", false);
            data.put("taskNo", task.taskNo());
            data.put("status", task.status());
            data.put("message", "审批任务已创建，审批人：" + task.approver());
            return json(data);
        });
    }

    @Tool("创建退货单（写操作）。调用前必须先执行 evaluateReturn；若需审批，必须先创建审批任务并传入 approvalTaskNo。"
            + "只有用户明确授权办理时才传 confirm=true；confirm=false 时仅返回预览，不产生任何数据")
    public String createReturnRequest(@P("单据编号") String orderNo,
                                      @P("退货原因，取值同 evaluateReturn") String reason,
                                      @P("退货商品件数") int items,
                                      @P("已提供的证据数量，质量问题需 >= 2") int evidenceCount,
                                      @P("已创建的审批任务号，没有则传空字符串") String approvalTaskNo,
                                      @P("用户是否已明确授权执行，true 才真正创建退货单") boolean confirm) {
        return toolSupport.run("createReturnRequest",
                orderNo + "|" + reason + "|" + items + "|" + evidenceCount + "|" + approvalTaskNo + "|" + confirm,
                () -> {
            BusinessDataService.OrderInfo order = requireOrder(orderNo);
            AfterSalesService.ReturnEvaluation evaluation = afterSalesService.evaluate(order, reason, items);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("action", "createReturnRequest");
            data.put("orderNo", order.orderNo());
            data.put("eligible", evaluation.eligible());
            data.put("requiresApproval", evaluation.requiresApproval());
            data.put("requiredEvidence", evaluation.requiredEvidence());
            data.put("department", order.department());
            if (!evaluation.eligible()) {
                data.put("executed", false);
                data.put("message", evaluation.message());
                return json(data);
            }
            if (!confirm) {
                data.put("executed", false);
                data.put("preview", true);
                data.put("message", "退货单预览，尚未创建；请用户确认后再以 confirm=true 调用");
                return json(data);
            }
            AfterSalesService.ReturnTask task = afterSalesService.createReturn(
                    currentTenant(), order, reason, items, evidenceCount, approvalTaskNo);
            data.put("executed", true);
            data.put("preview", false);
            data.put("returnNo", task.returnNo());
            data.put("status", task.status());
            data.put("approvalTaskNo", task.approvalTaskNo());
            data.put("message", "退货单已创建，已通知 " + task.department() + " 跟进");
            return json(data);
        });
    }

    private BusinessDataService.OrderInfo requireOrder(String orderNo) {
        BusinessDataService.OrderInfo order = businessDataService.findOrder(orderNo)
                .orElseThrow(() -> new IllegalArgumentException("未找到单据 " + orderNo));
        AgentContext context = AgentContextHolder.get();
        if (context != null && !order.tenantId().equalsIgnoreCase(context.tenantId())) {
            throw new BizException(403, "无权查看该租户的单据");
        }
        return order;
    }

    private String currentTenant() {
        AgentContext context = AgentContextHolder.get();
        return context == null || context.tenantId() == null ? "" : context.tenantId();
    }

    private static BigDecimal parseAmount(String amount, BigDecimal fallback) {
        if (amount == null || amount.isBlank()) {
            return fallback;
        }
        try {
            return new BigDecimal(amount.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("金额格式不正确：" + amount);
        }
    }

    private String json(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("结果序列化失败", e);
        }
    }
}
