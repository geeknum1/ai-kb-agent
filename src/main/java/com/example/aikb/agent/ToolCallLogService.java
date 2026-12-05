package com.example.aikb.agent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.mapper.ToolCallLogMapper;
import com.example.aikb.model.entity.ToolCallLog;
import lombok.RequiredArgsConstructor;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class ToolCallLogService {

    private final ToolCallLogMapper toolCallLogMapper;

    public void record(AgentContext context, String toolName, String args,
                       String resultSummary, boolean success, long elapsedMs) {
        ToolCallLog entity = new ToolCallLog();
        entity.setRequestId(context.requestId());
        entity.setSessionId(context.sessionId());
        entity.setUserId(context.userId());
        entity.setTenantId(context.tenantId());
        entity.setToolName(toolName);
        entity.setArgs(abbreviate(MaskingUtil.mask(args), 480));
        entity.setResultSummary(abbreviate(MaskingUtil.mask(resultSummary), 480));
        entity.setSuccess(success);
        entity.setElapsedMs((int) elapsedMs);
        entity.setCreateTime(LocalDateTime.now());
        try {
            toolCallLogMapper.insert(entity);
        } catch (Exception e) {
            log.warn("工具调用日志写入失败：{}", e.getMessage());
        }
    }

    public long countByRequestId(String requestId) {
        return toolCallLogMapper.selectCount(new LambdaQueryWrapper<ToolCallLog>()
                .eq(ToolCallLog::getRequestId, requestId));
    }

    private static String abbreviate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "...";
    }
}
