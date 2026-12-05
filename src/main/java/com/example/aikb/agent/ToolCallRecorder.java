package com.example.aikb.agent;

import com.example.aikb.model.dto.AgentChatResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 收集单次请求内实际发生的工具调用，供接口返回给前端展示；
 * 同时缓存本轮已执行过的「工具 + 参数」结果，避免模型重复调用。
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

    private final ThreadLocal<List<AgentChatResponse.ToolCallView>> calls =
            ThreadLocal.withInitial(ArrayList::new);
    private final ThreadLocal<Map<String, String>> results =
            ThreadLocal.withInitial(HashMap::new);

    public void add(String toolName, String args, boolean success, long elapsedMs) {
        calls.get().add(new AgentChatResponse.ToolCallView(toolName,
                LABELS.getOrDefault(toolName, toolName), args, success,
                SIDE_EFFECT_TOOLS.contains(toolName), elapsedMs));
    }

    public String cached(String toolName, String args) {
        return results.get().get(key(toolName, args));
    }

    public void remember(String toolName, String args, String result) {
        results.get().put(key(toolName, args), result);
    }

    public List<AgentChatResponse.ToolCallView> drain() {
        List<AgentChatResponse.ToolCallView> result = new ArrayList<>(calls.get());
        calls.remove();
        results.remove();
        return result;
    }

    public void clear() {
        calls.remove();
        results.remove();
    }

    private static String key(String toolName, String args) {
        return toolName + '\u0000' + args;
    }
}
