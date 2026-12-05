package com.example.aikb.agent.tools;

import com.example.aikb.agent.AgentContext;
import com.example.aikb.agent.AgentContextHolder;
import com.example.aikb.agent.AfterSalesService;
import com.example.aikb.agent.BusinessDataService;
import com.example.aikb.agent.PreviewTokenService;
import com.example.aikb.agent.ToolSupport;
import com.example.aikb.common.BizException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 售后退货工具：资格评估（只读）→ 审批任务（写）→ 退货单（写）。
 * <p>
 * 写工具分两阶段：confirm=false 只返回预览并签发 previewToken；
 * confirm=true 必须携带该凭证，服务端校验参数指纹（与预览一致、未过期、未使用）后才落库。
 * 这样「用户是否授权」由代码判定，不再依赖模型是否正确理解提示词。
 */
@Component
@RequiredArgsConstructor
public class AfterSalesTools {

    private static final String APPROVAL_TOOL = "createApprovalTask";
    private static final String RETURN_TOOL = "createReturnRequest";

    private final BusinessDataService businessDataService;
    private final AfterSalesService afterSalesService;
    private final ToolSupport toolSupport;
    private final PreviewTokenService previewTokenService;
    private final ObjectMapper objectMapper;

    @Tool("评估单据是否可以退货。根据签收时间、商品类目、退货原因、单据金额给出确定性结论，"
            + "返回 eligible（是否符合）、requiresApproval（是否需审批）、requiredEvidence（所需证据）、"
            + "message（结论说明）与 ruleBasis（规则依据）。必须先调用本工具再决定是否建单")
    public String evaluateReturn(@ToolMemoryId String memoryId,
                                 @P("单据编号，例如 SO20240101002") String orderNo,
                                 @P("退货原因，取值：QUALITY 质量问题 / NO_REASON 7 天无理由 / OTHER 其他") String reason,
                                 @P("退货商品件数") int items) {
        return toolSupport.run("evaluateReturn", orderNo + "|" + reason + "|" + items, memoryId, () -> {
            BusinessDataService.OrderInfo order = requireOrder(orderNo, memoryId);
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
            + "confirm=false 时只返回预览与 previewToken，不产生任何数据；"
            + "confirm=true 时必须携带该 previewToken，否则会被拒绝执行")
    public String createApprovalTask(@ToolMemoryId String memoryId,
                                     @P("业务单号，售后场景传退货单据编号") String bizNo,
                                     @P("单据金额，单位元") String amount,
                                     @P("退货原因，取值同 evaluateReturn") String reason,
                                     @P("用户是否已明确授权执行，true 才真正创建审批任务") boolean confirm,
                                     @P("confirm=false 预览返回的 previewToken，执行时必须原样带回") String previewToken) {
        return toolSupport.run(APPROVAL_TOOL, bizNo + "|" + amount + "|" + confirm, memoryId, () -> {
            BusinessDataService.OrderInfo order = requireOrder(bizNo, memoryId);
            BigDecimal orderAmount = parseAmount(amount, order.amount());
            String fingerprint = approvalFingerprint(order.orderNo(), orderAmount, reason);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("action", APPROVAL_TOOL);
            data.put("bizNo", order.orderNo());
            data.put("amount", orderAmount);
            boolean specialReason = "OTHER".equals(AfterSalesService.normalizeReason(reason));
            data.put("approver", orderAmount.compareTo(new BigDecimal("5000")) > 0 || specialReason
                    ? "区域售后主管" : "客服主管");
            if (!confirm) {
                data.put("executed", false);
                data.put("preview", true);
                data.put("previewToken", previewTokenService.issue(APPROVAL_TOOL, fingerprint));
                data.put("message", "审批任务预览，尚未创建；请用户确认后再以 confirm=true 并携带 previewToken 调用");
                return json(data);
            }
            if (!previewTokenService.consume(previewToken, APPROVAL_TOOL, fingerprint)) {
                data.put("executed", false);
                data.put("preview", false);
                data.put("error", "缺少有效的预览凭证或预览参数已变更，未执行。请先以 confirm=false 重新预览获取 previewToken");
                return json(data);
            }
            AfterSalesService.ApprovalTask task = afterSalesService.createApproval(
                    currentTenant(memoryId), order.orderNo(), orderAmount, reason);
            data.put("executed", true);
            data.put("preview", false);
            data.put("taskNo", task.taskNo());
            data.put("status", task.status());
            data.put("message", "审批任务已创建，审批人：" + task.approver());
            return json(data);
        });
    }

    @Tool("创建退货单（写操作）。调用前必须先执行 evaluateReturn；若需审批，必须先创建审批任务并传入 approvalTaskNo。"
            + "confirm=false 时只返回预览与 previewToken，不产生任何数据；"
            + "confirm=true 时必须携带该 previewToken，否则会被拒绝执行")
    public String createReturnRequest(@ToolMemoryId String memoryId,
                                      @P("单据编号") String orderNo,
                                      @P("退货原因，取值同 evaluateReturn") String reason,
                                      @P("退货商品件数") int items,
                                      @P("已提供的证据数量，质量问题需 >= 2") int evidenceCount,
                                      @P("已创建的审批任务号，没有则传空字符串") String approvalTaskNo,
                                      @P("用户是否已明确授权执行，true 才真正创建退货单") boolean confirm,
                                      @P("confirm=false 预览返回的 previewToken，执行时必须原样带回") String previewToken) {
        return toolSupport.run(RETURN_TOOL,
                orderNo + "|" + reason + "|" + items + "|" + evidenceCount + "|" + approvalTaskNo + "|" + confirm,
                memoryId,
                () -> {
            BusinessDataService.OrderInfo order = requireOrder(orderNo, memoryId);
            AfterSalesService.ReturnEvaluation evaluation = afterSalesService.evaluate(order, reason, items);
            String fingerprint = returnFingerprint(order.orderNo(), reason, items, evidenceCount);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("action", RETURN_TOOL);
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
                data.put("previewToken", previewTokenService.issue(RETURN_TOOL, fingerprint));
                data.put("message", "退货单预览，尚未创建；请用户确认后再以 confirm=true 并携带 previewToken 调用");
                return json(data);
            }
            if (!previewTokenService.consume(previewToken, RETURN_TOOL, fingerprint)) {
                data.put("executed", false);
                data.put("preview", false);
                data.put("error", "缺少有效的预览凭证或预览参数已变更，未执行。请先以 confirm=false 重新预览获取 previewToken");
                return json(data);
            }
            AfterSalesService.ReturnTask task = afterSalesService.createReturn(
                    currentTenant(memoryId), order, reason, items, evidenceCount, approvalTaskNo);
            data.put("executed", true);
            data.put("preview", false);
            data.put("returnNo", task.returnNo());
            data.put("status", task.status());
            data.put("approvalTaskNo", task.approvalTaskNo());
            data.put("message", "退货单已创建，已通知 " + task.department() + " 跟进");
            return json(data);
        });
    }

    private static String approvalFingerprint(String orderNo, BigDecimal amount, String reason) {
        return orderNo + "|" + (amount == null ? "" : amount.stripTrailingZeros().toPlainString())
                + "|" + AfterSalesService.normalizeReason(reason);
    }

    private static String returnFingerprint(String orderNo, String reason, int items, int evidenceCount) {
        return orderNo + "|" + AfterSalesService.normalizeReason(reason) + "|" + items + "|" + evidenceCount;
    }

    private BusinessDataService.OrderInfo requireOrder(String orderNo, String memoryId) {
        BusinessDataService.OrderInfo order = businessDataService.findOrder(orderNo)
                .orElseThrow(() -> new BizException(404, "未找到单据 " + orderNo + "，请核对单号"));
        AgentContext context = AgentContextHolder.get(memoryId);
        if (context != null && !order.tenantId().equalsIgnoreCase(context.tenantId())) {
            throw new BizException(403, "无权查看该租户的单据");
        }
        return order;
    }

    private String currentTenant(String memoryId) {
        AgentContext context = AgentContextHolder.get(memoryId);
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
