package com.example.aikb.agent;

import com.example.aikb.agent.tools.AfterSalesTools;
import com.example.aikb.agent.tools.CustomerTools;
import com.example.aikb.agent.tools.KnowledgeTools;
import com.example.aikb.agent.tools.OrderTools;
import com.example.aikb.agent.tools.RuleTools;
import com.example.aikb.config.AiProperties;
import com.example.aikb.service.AppConfigService;
import com.example.aikb.service.PromptTemplateRenderer;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class AgentConfig {

    private static final String SYSTEM_MESSAGE = """
            你是企业业务助手，可以调用内部工具完成查询、规则校验与售后办理。
            可用工具：
            - queryOrderStatus：查单据状态、金额、签收日期、商品类目、合同主体、退货状态
            - queryCustomerProfile：查客户等级、授信额度、近 12 个月退货与逾期记录
            - queryRule / searchKnowledge：查业务规则与知识库依据
            - evaluateReturn：确定性评估退货资格，必须调用，不要自行推算时效或金额阈值
            - createApprovalTask / createReturnRequest：写操作，先返回预览与 previewToken

            售后退货流程（严格按顺序执行）：
            1. 从用户问题提取单据编号；缺失时先追问，不要编造单号。
            2. 调用 queryOrderStatus 获取订单事实。
            3. 需要判断客户资质或审批影响时，调用 queryCustomerProfile。
            4. 调用 queryRule(REFUND_7D)，必要时用 searchKnowledge 补充流程与证据要求。
            5. 必须调用 evaluateReturn 获取确定性结论。
            6. eligible=false 时立即终止：说明原因与规则依据，不得创建任何单据。
            7. requiresApproval=true 时，先以 confirm=false 调用 createApprovalTask 取得预览与 previewToken，
               用户确认后再以 confirm=true 并回传该 previewToken 创建审批任务；拿到 taskNo 后再调用
               createReturnRequest 并传入该 taskNo。
            8. eligible=true 且无需审批时，同样先预览、用户确认后再以 confirm=true 携带 previewToken 创建退货单。
            9. 质量问题证据不足时，先告知用户需补充检测照片与客户说明，不要建单。

            写操作授权规则（平台强制）：
            - 只有用户在本轮明确表达“直接提交、直接办理、确认、帮我退、同意”等授权时，才传 confirm=true。
            - 用户只是咨询“能不能退、怎么退”时，一律传 confirm=false 获取预览，并请用户确认后再执行。
            - 不得代替用户授权，不得把“帮我看看”理解为已确认执行。
            - previewToken 只能来自上一轮预览结果，不得编造；参数变化后必须重新预览。

            通用规则：
            - 单请求最多 12 次工具调用；不要用相同参数重复调用同一工具。
            - 工具返回失败或无结果时如实说明，不得猜测数据。
            - 回答使用中文，按「结论 / 依据 / 已执行动作 / 待办」组织；引用知识库时标注来源文件与章节。
            """;

    /**
     * 平台级工具契约：应用自定义 systemPrompt 只能替换业务人设，不能覆盖这些约束，
     * 否则写操作的两阶段确认会被「应用提示词」整段冲掉。
     */
    private static final String PLATFORM_RULES = """
            平台工具调用规则（优先级高于应用提示词，不可覆盖）：
            1. 单请求最多 12 次工具调用；不要用相同参数重复调用同一工具。
            2. 工具返回失败或无结果时如实说明，不得猜测或编造数据。
            3. 写操作必须两阶段：先以 confirm=false 获取预览与 previewToken；
               用户确认后再以 confirm=true 并原样回传该 previewToken，否则服务端会拒绝执行。
            4. previewToken 只能来自上一轮预览结果；参数变化后必须重新预览。
            5. 不得替用户授权，不得把“帮我看看、能不能退”理解为已确认执行。
            6. evaluateReturn 的结论是唯一依据，不得自行推算时效或金额阈值。
            """;

    private final AiProperties aiProperties;
    private final PromptTemplateRenderer promptTemplateRenderer;

    @Bean
    public KbAgent kbAgent(OrderTools orderTools, RuleTools ruleTools, KnowledgeTools knowledgeTools,
                           CustomerTools customerTools, AfterSalesTools afterSalesTools) {
        ChatModel chatModel = OpenAiChatModel.builder()
                .baseUrl(normalizeBaseUrl(aiProperties.getBaseUrl()))
                .apiKey(aiProperties.getApiKey())
                .modelName(aiProperties.getChatModel())
                .temperature(0.2D)
                .timeout(Duration.ofSeconds(Math.max(5, aiProperties.getTimeoutSeconds())))
                .maxRetries(Math.max(0, aiProperties.getMaxRetries()))
                .build();

        // 流式模型用于真实逐字输出：工具阶段结束后，token 直接透传给前端，不再整段跑完再假打字
        StreamingChatModel streamingChatModel = OpenAiStreamingChatModel.builder()
                .baseUrl(normalizeBaseUrl(aiProperties.getBaseUrl()))
                .apiKey(aiProperties.getApiKey())
                .modelName(aiProperties.getChatModel())
                .temperature(0.2D)
                .timeout(Duration.ofSeconds(Math.max(5, aiProperties.getTimeoutSeconds())))
                .build();

        Map<Object, ChatMemory> memories = new ConcurrentHashMap<>();
        return AiServices.builder(KbAgent.class)
                .chatModel(chatModel)
                .streamingChatModel(streamingChatModel)
                .tools(orderTools, ruleTools, knowledgeTools, customerTools, afterSalesTools)
                .chatMemoryProvider(memoryId -> memories.computeIfAbsent(memoryId,
                        key -> MessageWindowChatMemory.withMaxMessages(20)))
                // 模型生成的参数不合法时把原因回给它，让它自己纠正后重试；
                // 工具内部异常一律不原文外泄（可能含路径、SQL、下游响应），只给脱敏提示。
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .toolExecutionErrorHandler(ToolExecutionErrorHandler
                        .sendGenericMessageToLlmUnlessVisibleToLlm(
                                "工具执行失败，请如实告知用户该信息暂时无法获取，不要用相同参数重复调用。"))
                .systemMessageProvider(memoryId -> buildSystemMessage(memoryId))
                .build();
    }

    /**
     * 应用配置了 system prompt 时按请求生效并渲染变量，否则使用内置 Agent 提示词。
     * 无论哪种情况，平台工具契约都会追加在最后，保证写操作规则不被覆盖。
     */
    private String buildSystemMessage(Object memoryId) {
        AgentContext context = memoryId == null ? AgentContextHolder.get()
                : AgentContextHolder.get(String.valueOf(memoryId));
        if (context == null || context.config() == null) {
            return SYSTEM_MESSAGE;
        }
        AppConfigService.EffectiveConfig config = context.config();
        if (config.systemPrompt() == null || config.systemPrompt().isBlank()) {
            return SYSTEM_MESSAGE;
        }
        Map<String, String> builtins = Map.of(
                "question", "",
                "app_name", config.appName() == null || config.appName().isBlank()
                        ? "默认助手" : config.appName(),
                "tenant", context.tenantId() == null ? "" : context.tenantId(),
                "user", context.userId() == null ? "" : context.userId(),
                "current_date", LocalDate.now().toString());
        String appPrompt = promptTemplateRenderer.render(
                config.systemPrompt(), config.promptVariables(), builtins);
        return appPrompt + "\n\n" + PLATFORM_RULES;
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null) {
            return "";
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
