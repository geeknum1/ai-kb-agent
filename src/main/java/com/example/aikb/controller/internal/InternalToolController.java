package com.example.aikb.controller.internal;

import com.example.aikb.common.BizException;
import com.example.aikb.common.Result;
import com.example.aikb.service.commerce.BizIdempotencyStore;
import com.example.aikb.service.commerce.BusinessToolService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Agent 工具回调入口（MCP tools/call 的轻量实现）。
 *
 * <p>入参：业务参数 + tenantId / operator（AI 服务从登录用户上下文透传）。
 * 出参统一为 Result&lt;String&gt;，data 是给人看的中文文本。</p>
 *
 * <p>幂等：写操作按「工具 + 租户 + 参数」算幂等键，24 小时内相同请求只执行一次，
 * 重试直接回放首次结果。读操作不做幂等，避免影响正常重复查询。</p>
 */
@Slf4j
@RestController
@RequestMapping("/internal/tools")
@RequiredArgsConstructor
public class InternalToolController {

    /** 有副作用的工具，需要幂等保护 */
    private static final Set<String> WRITE_TOOLS = Set.of("createApprovalTask", "createReturnRequest");

    private final BusinessToolService tools;
    private final BizIdempotencyStore idempotencyStore;
    private final ObjectMapper objectMapper;
    private final com.example.aikb.service.TraceSpanService traceSpanService;

    @PostMapping("/{toolName}")
    public Result<String> invoke(@PathVariable("toolName") String toolName, @RequestBody Map<String, Object> args) {
        String tenantId = str(args.get("tenantId"), "default");
        String operator = str(args.get("operator"), "agent");
        log.info("Agent 工具回调 tool={} tenant={} operator={}", toolName, tenantId, operator);

        if (!WRITE_TOOLS.contains(toolName)) {
            return Result.ok(execute(toolName, args, tenantId, operator).text());
        }
        String key = idemKey(toolName, tenantId, args);
        Optional<String> cached = idempotencyStore.find(key);
        if (cached.isPresent()) {
            return Result.ok(cached.get() + "\n（幂等拦截：24 小时内相同参数已执行，这里返回首次结果）");
        }
        if (!idempotencyStore.claim(key, toolName)) {
            String first = idempotencyStore.find(key).orElse("该操作正在处理中，请稍后按单号查询结果");
            return Result.ok(first + "\n（幂等拦截：并发或重复提交，未重复执行）");
        }
        try {
            ToolResult result = execute(toolName, args, tenantId, operator);
            if (!result.success()) {
                // 业务拒绝（如校验未通过）不进入幂等缓存，否则后续修正后的提交会被历史失败结果挡住
                idempotencyStore.release(key);
                return Result.ok(result.text());
            }
            idempotencyStore.complete(key, result.text());
            return Result.ok(result.text());
        } catch (RuntimeException e) {
            idempotencyStore.release(key);
            throw e;
        }
    }

    private record ToolResult(String text, boolean success) {
    }

    private ToolResult execute(String toolName, Map<String, Object> args, String tenantId, String operator) {
        long start = System.currentTimeMillis();
        boolean success = true;
        try {
            String text = switch (toolName) {
                case "queryOrderStatus" -> tools.queryOrderStatus(tenantId, required(args, "orderNo"));
                case "queryCustomerProfile" -> tools.queryCustomerProfile(tenantId, required(args, "keyword"));
                case "queryRule" -> tools.queryRule(tenantId, required(args, "ruleCode"));
                case "queryOrders" -> tools.queryOrders(tenantId, str(args.get("status"), null),
                        str(args.get("keyword"), null), integer(args.get("limit")));
                case "queryPendingTasks" -> tools.queryPendingTasks(tenantId);
                case "queryInventory" -> tools.queryInventory(tenantId,
                        str(args.get("keyword"), null), str(args.get("status"), null));
                case "queryApprovalTask" -> tools.queryApprovalTask(tenantId,
                        str(args.get("taskNo"), null), str(args.get("status"), null));
                case "evaluateReturn" -> tools.evaluateReturn(tenantId, required(args, "orderNo"),
                        str(args.get("reason"), null), str(args.get("items"), null));
                case "createApprovalTask" -> tools.createApprovalTask(tenantId, operator,
                        required(args, "bizNo"), decimal(args.get("amount")), str(args.get("reason"), null),
                        bool(args.get("confirm")), str(args.get("previewToken"), null));
                case "createReturnRequest" -> tools.createReturnRequest(tenantId, operator,
                        required(args, "orderNo"), str(args.get("reason"), null), str(args.get("items"), null),
                        integer(args.get("evidenceCount")), str(args.get("approvalTaskNo"), null),
                        bool(args.get("confirm")), str(args.get("previewToken"), null));
                default -> throw new BizException(404, "未知工具：" + toolName);
            };
            return new ToolResult(text, true);
        } catch (BizException e) {
            // 业务拒绝不抛给 AI，转成可读文本，让 Agent 能向用户解释原因
            success = false;
            return new ToolResult("【业务系统提示】" + e.getMessage(), false);
        } finally {
            traceSpanService.recordCurrent("tool." + toolName, start,
                    System.currentTimeMillis() - start, success, "tenant=" + tenantId);
        }
    }

    /**
     * 幂等键：优先用调用方显式传入的 requestId，否则用「工具+租户+排序后的参数」摘要。
     * 显式传入的 requestId 不参与摘要本身，避免同一请求算不出同一个键。
     */
    private String idemKey(String toolName, String tenantId, Map<String, Object> args) {
        String explicit = str(args.get("requestId"), null);
        if (explicit != null && !explicit.isBlank()) {
            return toolName + ":" + tenantId + ":" + explicit;
        }
        Map<String, Object> sorted = new TreeMap<>(args);
        sorted.remove("requestId");
        sorted.remove("previewToken");
        try {
            return toolName + ":" + tenantId + ":" + sha256(objectMapper.writeValueAsString(sorted));
        } catch (Exception e) {
            throw new BizException(500, "幂等键计算失败：" + e.getMessage());
        }
    }

    private String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.substring(0, 32);
        } catch (Exception e) {
            throw new BizException(500, "摘要计算失败：" + e.getMessage());
        }
    }

    private String required(Map<String, Object> args, String key) {
        String v = str(args.get(key), null);
        if (v == null || v.isBlank()) {
            throw new BizException(400, "缺少参数：" + key);
        }
        return v;
    }

    private String str(Object v, String def) {
        return v == null ? def : String.valueOf(v);
    }

    private boolean bool(Object v) {
        return v != null && Boolean.parseBoolean(String.valueOf(v));
    }

    private Integer integer(Object v) {
        if (v == null) {
            return 0;
        }
        try {
            return Integer.valueOf(String.valueOf(v));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private BigDecimal decimal(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}