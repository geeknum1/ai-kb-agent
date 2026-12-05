package com.example.aikb.agent;

import com.example.aikb.model.dto.AgentChatResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 收集单次请求内实际发生的工具调用，供接口返回给前端展示；
 * 同时缓存本轮已执行过的「工具 + 参数」结果，避免模型重复调用。
 * <p>
 * 状态按 memoryId 隔离：流式与并行工具调用会在不同线程执行，不能用 ThreadLocal 承载。
 */
@Component
public class ToolCallRecorder {

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("queryOrderStatus", "查单据"),
            Map.entry("queryCustomerProfile", "查客户"),
            Map.entry("queryRule", "查规则"),
            Map.entry("searchKnowledge", "查知识库"),
            Map.entry("evaluateReturn", "退货评估"),
            Map.entry("createApprovalTask", "创建审批任务"),
            Map.entry("createReturnRequest", "创建退货单")
    );

    private static final Set<String> SIDE_EFFECT_TOOLS =
            Set.of("createApprovalTask", "createReturnRequest");

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public void open(String memoryId) {
        sessions.put(key(memoryId), new Session());
    }

    public void add(String memoryId, String toolName, String args, boolean success, long elapsedMs) {
        sessions.computeIfAbsent(key(memoryId), ignored -> new Session()).calls.add(
                new AgentChatResponse.ToolCallView(toolName,
                        LABELS.getOrDefault(toolName, toolName), args, success,
                        SIDE_EFFECT_TOOLS.contains(toolName), elapsedMs));
    }

    public String cached(String memoryId, String toolName, String args) {
        Session session = sessions.get(key(memoryId));
        return session == null ? null : session.results.get(cacheKey(toolName, args));
    }

    public void remember(String memoryId, String toolName, String args, String result) {
        sessions.computeIfAbsent(key(memoryId), ignored -> new Session())
                .results.put(cacheKey(toolName, args), result);
    }

    public List<AgentChatResponse.ToolCallView> drain(String memoryId) {
        Session session = sessions.remove(key(memoryId));
        return session == null ? List.of() : new ArrayList<>(session.calls);
    }

    public void clear(String memoryId) {
        sessions.remove(key(memoryId));
    }

    private static String key(String memoryId) {
        return memoryId == null ? "" : memoryId;
    }

    private static String cacheKey(String toolName, String args) {
        return toolName + '\u0000' + args;
    }

    private static final class Session {
        private final List<AgentChatResponse.ToolCallView> calls =
                Collections.synchronizedList(new ArrayList<>());
        private final Map<String, String> results = new ConcurrentHashMap<>();
    }
}
