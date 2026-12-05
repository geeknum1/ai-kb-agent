package com.example.aikb.agent;

import com.example.aikb.common.BizException;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 售后业务服务：退货资格评估、审批任务、退货单。
 * 评估与阈值判断全部是确定性代码，模型只负责按流程调用与解释结果。
 */
@Service
@RequiredArgsConstructor
public class AfterSalesService {

    private static final BigDecimal APPROVAL_AMOUNT_THRESHOLD = new BigDecimal("5000");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final BusinessDataService businessDataService;
    private final Map<String, ApprovalTask> approvals = new ConcurrentHashMap<>();
    private final Map<String, ReturnTask> returns = new ConcurrentHashMap<>();
    private final AtomicInteger approvalSeq = new AtomicInteger();
    private final AtomicInteger returnSeq = new AtomicInteger();

    public ReturnEvaluation evaluate(BusinessDataService.OrderInfo order, String rawReason, int items) {
        String reason = normalizeReason(rawReason);
        String reasonLabel = reasonLabel(reason);
        int windowDays = order.signedAt() == null ? -1
                : (int) ChronoUnit.DAYS.between(order.signedAt(), LocalDate.now());
        String ruleBasis = reason.equals("QUALITY")
                ? "REFUND_7D《7 天无理由退货》及《售后管理办法》3.2"
                : "REFUND_7D《7 天无理由退货》";

        ReturnTask existing = findExistingReturn(order.tenantId(), order.orderNo(), reason);
        if (existing != null) {
            return new ReturnEvaluation(true, true, false, windowDays, reason, reasonLabel,
                    List.of(), "该单据已存在相同原因的退货单，请勿重复创建", existing.returnNo(), ruleBasis);
        }
        if (!"已完成".equals(order.status())) {
            return new ReturnEvaluation(false, false, false, windowDays, reason, reasonLabel,
                    List.of(), "单据当前状态为「" + order.status() + "」，仅已完成/已签收单据可申请售后", null,
                    ruleBasis);
        }
        if (windowDays < 0) {
            return new ReturnEvaluation(false, false, false, windowDays, reason, reasonLabel,
                    List.of(), "缺少签收日期，无法判断售后时效", null, ruleBasis);
        }
        if (items <= 0) {
            return new ReturnEvaluation(false, false, false, windowDays, reason, reasonLabel,
                    List.of(), "退货数量不合法，请确认要退的商品件数", null, ruleBasis);
        }

        List<String> requiredEvidence = new ArrayList<>();
        if (reason.equals("QUALITY")) {
            requiredEvidence.add("检测照片");
            requiredEvidence.add("客户说明");
        } else if (reason.equals("NO_REASON")) {
            if (windowDays > 7) {
                return new ReturnEvaluation(false, false, false, windowDays, reason, reasonLabel,
                        List.of(), "已签收 " + windowDays + " 天，超出 7 天无理由退货窗口", null, ruleBasis);
            }
            if (isExcludedCategory(order.category())) {
                return new ReturnEvaluation(false, false, false, windowDays, reason, reasonLabel,
                        List.of(), "商品类目为「" + order.category() + "」，属于无理由退货除外范围", null,
                        ruleBasis);
            }
        }

        boolean requiresApproval = order.amount().compareTo(APPROVAL_AMOUNT_THRESHOLD) > 0
                || reason.equals("OTHER");
        String message = requiresApproval
                ? "符合售后条件，因金额超过 5000 元或属于特殊原因，需先创建主管审批任务"
                : "符合售后条件，可直接创建退货单";
        return new ReturnEvaluation(true, false, requiresApproval, windowDays, reason, reasonLabel,
                requiredEvidence, message, null, ruleBasis);
    }

    public ApprovalTask createApproval(String tenantId, String bizNo, BigDecimal amount, String rawReason) {
        String reason = normalizeReason(rawReason);
        String key = tenantId + "|" + bizNo.toUpperCase(Locale.ROOT) + "|" + reason;
        return approvals.computeIfAbsent(key, ignored -> new ApprovalTask(
                "AP" + LocalDate.now().format(DATE) + String.format("%03d", approvalSeq.incrementAndGet()),
                tenantId, bizNo.toUpperCase(Locale.ROOT), "RETURN", amount, reason, reasonLabel(reason),
                amount.compareTo(APPROVAL_AMOUNT_THRESHOLD) > 0 || reason.equals("OTHER")
                        ? "区域售后主管" : "客服主管",
                "待审批", LocalDateTime.now()));
    }

    public ReturnTask createReturn(String tenantId, BusinessDataService.OrderInfo order, String rawReason,
                                   int items, int evidenceCount, String approvalTaskNo) {
        String reason = normalizeReason(rawReason);
        ReturnTask existing = findExistingReturn(tenantId, order.orderNo(), reason);
        if (existing != null) {
            return existing;
        }
        ReturnEvaluation evaluation = evaluate(order, reason, items);
        if (!evaluation.eligible()) {
            throw new BizException(409, evaluation.message());
        }
        if (evaluation.requiresApproval()) {
            ApprovalTask approval = approvalTaskNo == null || approvalTaskNo.isBlank()
                    ? null : approvals.get(tenantId + "|" + order.orderNo() + "|" + reason);
            if (approval == null || !approval.taskNo().equalsIgnoreCase(approvalTaskNo.trim())) {
                throw new BizException(409, "该退货需先创建审批任务，请先调用 createApprovalTask");
            }
        }
        int required = evaluation.requiredEvidence().size();
        if (evidenceCount < required) {
            throw new BizException(400, "证据不足，需提供 " + required + " 项："
                    + String.join("、", evaluation.requiredEvidence()));
        }
        ReturnTask task = new ReturnTask(
                "RT" + LocalDate.now().format(DATE) + String.format("%03d", returnSeq.incrementAndGet()),
                tenantId, order.orderNo(), reason, evaluation.reasonLabel(), items, evidenceCount,
                approvalTaskNo == null || approvalTaskNo.isBlank() ? null : approvalTaskNo.trim(),
                order.department(), evaluation.requiresApproval() ? "待审批" : "已受理", LocalDateTime.now());
        returns.put(tenantId + "|" + order.orderNo() + "|" + reason, task);
        businessDataService.markReturnStatus(order.orderNo(), task.status());
        return task;
    }

    public static String normalizeReason(String rawReason) {
        String value = rawReason == null ? "" : rawReason.trim().toUpperCase(Locale.ROOT);
        if (value.contains("QUALITY") || value.contains("质量")) {
            return "QUALITY";
        }
        if (value.contains("NO_REASON") || value.contains("无理由") || value.contains("7天")
                || value.contains("七天")) {
            return "NO_REASON";
        }
        return "OTHER";
    }

    public static String reasonLabel(String reason) {
        return switch (reason) {
            case "QUALITY" -> "质量问题";
            case "NO_REASON" -> "7 天无理由";
            default -> "其他原因";
        };
    }

    private ReturnTask findExistingReturn(String tenantId, String orderNo, String reason) {
        return returns.get(tenantId + "|" + orderNo.toUpperCase(Locale.ROOT) + "|" + reason);
    }

    private static boolean isExcludedCategory(String category) {
        if (category == null) {
            return false;
        }
        return category.contains("生鲜") || category.contains("定制");
    }

    public record ReturnEvaluation(boolean eligible, boolean duplicated, boolean requiresApproval,
                                   int windowDays, String reasonCode, String reasonLabel,
                                   List<String> requiredEvidence, String message,
                                   String existingReturnNo, String ruleBasis) {
    }

    public record ApprovalTask(String taskNo, String tenantId, String bizNo, String type,
                               BigDecimal amount, String reason, String reasonLabel,
                               String approver, String status, LocalDateTime createTime) {
    }

    public record ReturnTask(String returnNo, String tenantId, String orderNo, String reason,
                             String reasonLabel, int items, int evidenceCount, String approvalTaskNo,
                             String department, String status, LocalDateTime createTime) {
    }
}
