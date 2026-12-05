package com.example.aikb.agent;

import com.example.aikb.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * 工具执行统一入口：权限校验、调用次数限制、异常兜底、敏感信息脱敏、调用日志。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToolSupport {

    private final ToolPermissionService permissionService;
    private final ToolCallLogService logService;
    private final ToolCallRecorder recorder;

    public String run(String toolName, String args, Supplier<String> action) {
        AgentContext context = AgentContextHolder.get();
        long start = System.currentTimeMillis();
        if (context == null) {
            return "当前缺少用户上下文，无法执行工具查询。";
        }
        if (!permissionService.isAllowed(context, toolName)) {
            return finish(context, toolName, args, "无权限：当前用户无权访问该数据。", false, start);
        }
        String cached = recorder.cached(toolName, args);
        if (cached != null) {
            return cached + "\n\n提示：本轮已执行过相同查询，请直接使用该结果，不要重复调用。";
        }
        if (!ToolInvocationGuard.tryAcquire()) {
            return finish(context, toolName, args,
                    "本轮工具调用次数已达上限，请基于已有信息直接回答。", false, start);
        }
        try {
            String result = MaskingUtil.mask(action.get());
            return finish(context, toolName, args, result, true, start);
        } catch (BizException e) {
            return finish(context, toolName, args, e.getMessage(), false, start);
        } catch (IllegalArgumentException e) {
            return finish(context, toolName, args, "参数不合法：" + e.getMessage(), false, start);
        } catch (Exception e) {
            log.warn("工具 {} 执行失败：{}", toolName, e.getMessage());
            return finish(context, toolName, args, "执行失败：" + e.getMessage(), false, start);
        }
    }

    private String finish(AgentContext context, String toolName, String args,
                          String result, boolean success, long start) {
        long elapsed = System.currentTimeMillis() - start;
        logService.record(context, toolName, args, result, success, elapsed);
        recorder.add(toolName, args, success, elapsed);
        if (success) {
            recorder.remember(toolName, args, result);
        }
        return result;
    }
}
