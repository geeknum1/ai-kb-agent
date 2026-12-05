package com.example.aikb.service;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.common.RequestId;
import com.example.aikb.common.SseSender;
import com.example.aikb.config.AiProperties;
import com.example.aikb.infra.LlmClient;
import com.example.aikb.infra.ModelCircuitBreaker;
import com.example.aikb.infra.StreamingLlmClient;
import com.example.aikb.memory.ChatMemoryStore;
import com.example.aikb.model.dto.AskRequest;
import com.example.aikb.model.dto.AskResponse;
import com.example.aikb.rag.ChunkVector;
import com.example.aikb.rag.EmbeddingClient;
import com.example.aikb.rag.Reranker;
import com.example.aikb.rag.RetrievalHit;
import com.example.aikb.rag.ScoredChunk;
import com.example.aikb.rag.VectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private static final String SYSTEM_PROMPT = """
            你是企业知识库助手。你只能依据用户提供的「资料」回答，禁止使用资料之外的知识或自行编造。
            如果资料中没有足以回答问题的依据，必须只回答「知识库中未找到相关信息」，不要补充解释或猜测。
            回答使用中文，简洁准确；引用资料时在句末用【来源：编号】标注依据，编号与资料列表一致。
            """;

    /** 规范拒答话术，用于识别模型自主拒答 */
    private static final String REFUSED_MARK = "知识库中未找到相关信息";
    private static final String NO_RESULT_ANSWER = "知识库中未找到相关信息。请先上传相关资料，或换一种问法再试。";
    private static final String DEGRADED_ANSWER = "服务暂时繁忙，已为您降级处理，请稍后再试。";

    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;
    private final Reranker reranker;
    private final LlmClient llmClient;
    private final StreamingLlmClient streamingLlmClient;
    private final ChatMemoryStore chatMemoryStore;
    private final ModelCircuitBreaker circuitBreaker;
    private final LlmUsageService llmUsageService;
    private final AiProperties aiProperties;
    private final AppConfigService appConfigService;
    private final KeywordRecallService keywordRecallService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final PromptTemplateRenderer promptTemplateRenderer;
    private final RetrievalLogService retrievalLogService;

    public AskResponse ask(AskRequest request) {
        long start = System.currentTimeMillis();
        String requestId = RequestId.current();
        AiProperties.Rag rag = aiProperties.getRag();
        String sessionId = request.sessionId() == null || request.sessionId().isBlank()
                ? UUID.randomUUID().toString()
                : request.sessionId();
        String question = request.question().trim();
        AuthUser authUser = AuthContext.require();
        String userId = authUser.username();
        String tenantId = authUser.tenantId();
        String memoryId = memoryKey(tenantId, userId, sessionId);
        AppConfigService.EffectiveConfig config = appConfigService.resolve(request.appId(), tenantId);

        llmUsageService.checkQuota(userId);
        List<Reranker.RankedChunk> hits = retrieveWithLog("rag", request.appId(), null, question,
                request.topK(), tenantId, userId, config);

        if (hits.isEmpty()) {
            log.info("检索无命中，拒答。requestId={}，session={}，问题：{}", requestId, sessionId, question);
            chatMemoryStore.append(memoryId, question, NO_RESULT_ANSWER);
            return new AskResponse(requestId, sessionId, NO_RESULT_ANSWER, true, false,
                    List.of(), 0, 0, System.currentTimeMillis() - start);
        }

        if (!circuitBreaker.allowRequest()) {
            log.warn("熔断打开，直接降级。requestId={}", requestId);
            llmUsageService.record(requestId, sessionId, userId, tenantId, "rag", 0, 0, false,
                    System.currentTimeMillis() - start);
            return degraded(requestId, sessionId, hits, start);
        }

        ChatMemoryStore.Snapshot memory = chatMemoryStore.snapshot(memoryId);
        String basePrompt = config.systemPrompt() == null || config.systemPrompt().isBlank()
                ? SYSTEM_PROMPT : config.systemPrompt();
        basePrompt = promptTemplateRenderer.render(basePrompt, config.promptVariables(),
                promptBuiltins(question, config.appName(), tenantId, userId));
        String systemPrompt = memory.summary().isBlank()
                ? basePrompt
                : basePrompt + "\n历史对话摘要：" + memory.summary();
        String userPrompt = buildUserPrompt(hits, question, memory.messages(), rag.getMaxContextTokens());

        LlmClient.ChatResult result;
        try {
            result = llmClient.chat(systemPrompt, memory.messages(), userPrompt);
            circuitBreaker.onSuccess();
        } catch (Exception e) {
            circuitBreaker.onFailure();
            log.warn("模型调用失败，降级返回。requestId={}，原因：{}", requestId, e.getMessage());
            llmUsageService.record(requestId, sessionId, userId, tenantId, "rag", 0, 0, false,
                    System.currentTimeMillis() - start);
            return degraded(requestId, sessionId, hits, start);
        }

        llmUsageService.record(requestId, sessionId, userId, tenantId, "rag",
                result.promptTokens(), result.completionTokens(), true,
                System.currentTimeMillis() - start);
        chatMemoryStore.append(memoryId, question, result.answer());

        boolean refused = isRefused(result.answer());
        List<AskResponse.SourceRef> sources = refused ? List.of() : toSourceRefs(hits);
        return new AskResponse(requestId, sessionId, result.answer(), refused, false, sources,
                result.promptTokens(), result.completionTokens(),
                System.currentTimeMillis() - start);
    }

    /**
     * SSE 流式问答：先下发来源，再逐段推送模型输出。
     */
    public void streamAsk(AskRequest request, SseEmitter emitter) {
        long start = System.currentTimeMillis();
        String requestId = RequestId.current();
        AiProperties.Rag rag = aiProperties.getRag();
        String sessionId = request.sessionId() == null || request.sessionId().isBlank()
                ? UUID.randomUUID().toString()
                : request.sessionId();
        String question = request.question().trim();
        AuthUser authUser = AuthContext.require();
        String userId = authUser.username();
        String tenantId = authUser.tenantId();
        String memoryId = memoryKey(tenantId, userId, sessionId);

        AppConfigService.EffectiveConfig config;
        try {
            config = appConfigService.resolve(request.appId(), tenantId);
        } catch (BizException e) {
            SseSender.send(emitter, "error", Map.of("message", e.getMessage()));
            SseSender.complete(emitter);
            return;
        }

        try {
            llmUsageService.checkQuota(userId);
        } catch (BizException e) {
            SseSender.send(emitter, "error", Map.of("message", e.getMessage()));
            SseSender.complete(emitter);
            return;
        }

        List<Reranker.RankedChunk> hits = retrieveWithLog("rag", request.appId(), null, question,
                request.topK(), tenantId, userId, config);
        if (hits.isEmpty()) {
            chatMemoryStore.append(memoryId, question, NO_RESULT_ANSWER);
            SseSender.send(emitter, "meta", metaPayload(requestId, sessionId, List.of()));
            SseSender.send(emitter, "delta", Map.of("text", NO_RESULT_ANSWER));
            SseSender.send(emitter, "done", donePayload(requestId, 0, 0, start, true, false));
            SseSender.complete(emitter);
            return;
        }

        if (!circuitBreaker.allowRequest()) {
            log.warn("熔断打开，流式请求直接降级。requestId={}", requestId);
            llmUsageService.record(requestId, sessionId, userId, tenantId, "rag", 0, 0, false, 0);
            SseSender.send(emitter, "meta", metaPayload(requestId, sessionId, hits));
            SseSender.send(emitter, "delta", Map.of("text", DEGRADED_ANSWER));
            SseSender.send(emitter, "done", donePayload(requestId, 0, 0, start, false, true));
            SseSender.complete(emitter);
            return;
        }

        ChatMemoryStore.Snapshot memory = chatMemoryStore.snapshot(memoryId);
        String basePrompt = config.systemPrompt() == null || config.systemPrompt().isBlank()
                ? SYSTEM_PROMPT : config.systemPrompt();
        basePrompt = promptTemplateRenderer.render(basePrompt, config.promptVariables(),
                promptBuiltins(question, config.appName(), tenantId, userId));
        String systemPrompt = memory.summary().isBlank()
                ? basePrompt
                : basePrompt + "\n历史对话摘要：" + memory.summary();
        String userPrompt = buildUserPrompt(hits, question, memory.messages(), rag.getMaxContextTokens());
        SseSender.send(emitter, "meta", metaPayload(requestId, sessionId, hits));

        StringBuilder answer = new StringBuilder();
        try {
            LlmClient.ChatResult result = streamingLlmClient.streamChat(systemPrompt, memory.messages(),
                    userPrompt, delta -> {
                        answer.append(delta);
                        SseSender.send(emitter, "delta", Map.of("text", delta));
                    });
            circuitBreaker.onSuccess();

            int promptTokens = result.promptTokens() > 0
                    ? result.promptTokens() : estimatePromptTokens(systemPrompt, userPrompt, memory.messages());
            int completionTokens = result.completionTokens() > 0
                    ? result.completionTokens() : estimateTokens(answer.toString());
            long elapsed = System.currentTimeMillis() - start;
            llmUsageService.record(requestId, sessionId, userId, tenantId, "rag",
                    promptTokens, completionTokens, true, elapsed);
            chatMemoryStore.append(memoryId, question, answer.toString());
            SseSender.send(emitter, "done",
                    donePayload(requestId, promptTokens, completionTokens, start,
                            isRefused(answer.toString()), false));
        } catch (Exception e) {
            circuitBreaker.onFailure();
            log.warn("流式问答失败，降级处理。requestId={}，原因：{}", requestId, e.getMessage());
            llmUsageService.record(requestId, sessionId, userId, tenantId, "rag", 0, 0, false,
                    System.currentTimeMillis() - start);
            if (answer.length() == 0) {
                SseSender.send(emitter, "delta", Map.of("text", DEGRADED_ANSWER));
            }
            SseSender.send(emitter, "done", donePayload(requestId, 0, 0, start, false, true));
        } finally {
            SseSender.complete(emitter);
        }
    }

    private Map<String, Object> metaPayload(String requestId, String sessionId,
                                            List<Reranker.RankedChunk> hits) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("requestId", requestId);
        meta.put("sessionId", sessionId);
        meta.put("sources", toSourceRefs(hits));
        return meta;
    }

    private Map<String, Object> donePayload(String requestId, int promptTokens, int completionTokens,
                                            long start, boolean refused, boolean degraded) {
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("requestId", requestId);
        done.put("promptTokens", promptTokens);
        done.put("completionTokens", completionTokens);
        done.put("elapsedMs", System.currentTimeMillis() - start);
        done.put("refused", refused);
        done.put("degraded", degraded);
        return done;
    }

    private List<AskResponse.SourceRef> toSourceRefs(List<Reranker.RankedChunk> hits) {
        List<AskResponse.SourceRef> sources = new ArrayList<>(hits.size());
        for (Reranker.RankedChunk hit : hits) {
            ChunkVector chunk = hit.chunk();
            sources.add(new AskResponse.SourceRef(
                    chunk.docId(), chunk.fileName(), chunk.sectionTitle(), chunk.chunkIndex(),
                    round(hit.score()), preview(chunk.text(), 120)));
        }
        return sources;
    }

    private int estimatePromptTokens(String systemPrompt, String userPrompt,
                                     List<LlmClient.ChatMessage> history) {
        int total = estimateTokens(systemPrompt) + estimateTokens(userPrompt);
        for (LlmClient.ChatMessage message : history) {
            total += estimateTokens(message.content());
        }
        return total;
    }

    /**
     * 供 Agent 工具复用的知识库检索：不做回答生成，只返回重排后的切片。
     */
    public List<RetrievalHit> retrieve(String question, int topK, String tenantId) {
        return retrieve(question, topK, tenantId, appConfigService.resolve(null, tenantId));
    }

    /**
     * 供 Agent 工具复用：按传入的应用配置检索，不生成回答。
     */
    public List<RetrievalHit> retrieve(String question, int topK, String tenantId,
                                       AppConfigService.EffectiveConfig config) {
        String userId = AuthContext.get() == null ? null : AuthContext.get().username();
        List<RetrievalHit> hits = new ArrayList<>();
        for (Reranker.RankedChunk hit : retrieveWithLog("agent", config.appId(), null, question,
                topK, tenantId, userId, config)) {
            ChunkVector chunk = hit.chunk();
            hits.add(new RetrievalHit(chunk.docId(), chunk.fileName(), chunk.sectionTitle(),
                    chunk.chunkIndex(), round(hit.score()), chunk.text()));
        }
        return hits;
    }

    private AskResponse degraded(String requestId, String sessionId,
                                 List<Reranker.RankedChunk> hits, long start) {
        List<AskResponse.SourceRef> sources = new ArrayList<>(hits.size());
        for (Reranker.RankedChunk hit : hits) {
            ChunkVector chunk = hit.chunk();
            sources.add(new AskResponse.SourceRef(
                    chunk.docId(), chunk.fileName(), chunk.sectionTitle(), chunk.chunkIndex(),
                    round(hit.score()), preview(chunk.text(), 120)));
        }
        return new AskResponse(requestId, sessionId, DEGRADED_ANSWER, false, true, sources,
                0, 0, System.currentTimeMillis() - start);
    }

    /**
     * 命中测试：按应用/知识库范围检索，返回带语义分与词面分的候选，minScore 不生效便于调参。
     */
    public List<Reranker.RankedChunk> hitTest(String question, Long appId, Long kbId,
                                              Integer topK, String tenantId) {
        AppConfigService.EffectiveConfig resolved = appConfigService.resolve(appId, tenantId);
        AppConfigService.EffectiveConfig config = resolved;
        if (kbId != null) {
            List<Long> docIds = knowledgeBaseService.docIdsOfKbs(List.of(kbId), tenantId);
            config = new AppConfigService.EffectiveConfig(resolved.appId(), resolved.appName(),
                    resolved.systemPrompt(), resolved.promptVariables(), resolved.topK(), 0D,
                    resolved.recallTopN(), resolved.hybridEnabled(), resolved.semanticWeight(),
                    resolved.lexicalWeight(), docIds);
        } else {
            config = new AppConfigService.EffectiveConfig(resolved.appId(), resolved.appName(),
                    resolved.systemPrompt(), resolved.promptVariables(), resolved.topK(), 0D,
                    resolved.recallTopN(), resolved.hybridEnabled(), resolved.semanticWeight(),
                    resolved.lexicalWeight(), resolved.docIds());
        }
        String userId = AuthContext.get() == null ? null : AuthContext.get().username();
        return retrieveWithLog("hit_test", appId, kbId, question, topK == null ? 10 : topK,
                tenantId, userId, config);
    }

    private List<Reranker.RankedChunk> retrieveWithLog(String scene, Long appId, Long kbId,
                                                       String question, Integer topK, String tenantId,
                                                       String userId,
                                                       AppConfigService.EffectiveConfig config) {
        long start = System.currentTimeMillis();
        List<Reranker.RankedChunk> hits = rankedHits(question, topK, tenantId, config);
        retrievalLogService.record(requestId(), scene, appId, kbId, tenantId, userId, question,
                hits, System.currentTimeMillis() - start);
        return hits;
    }

    private static String requestId() {
        return RequestId.current();
    }

    private List<Reranker.RankedChunk> rankedHits(String question, Integer requestTopK,
                                                  String tenantId,
                                                  AppConfigService.EffectiveConfig config) {
        AiProperties.Rag rag = aiProperties.getRag();
        List<Long> docIds = config.docIds();
        int recallCount = Math.max(1, config.recallTopN());
        if (vectorStore.supportsFullScan()) {
            int size = vectorStore.size();
            if (size > 0 && size <= rag.getRerankFullScanThreshold()) {
                recallCount = Math.max(recallCount, size);
            }
        }

        float[] questionVector = embeddingClient.embed(question);
        List<ScoredChunk> candidates = new ArrayList<>(
                vectorStore.search(questionVector, recallCount, -1D, tenantId, docIds));

        if (config.hybridEnabled()) {
            Set<Long> seen = new HashSet<>();
            for (ScoredChunk candidate : candidates) {
                seen.add(candidate.chunk().chunkId());
            }
            for (ScoredChunk keywordHit : keywordRecallService.recall(question, recallCount, tenantId, docIds)) {
                if (seen.add(keywordHit.chunk().chunkId())) {
                    candidates.add(keywordHit);
                }
            }
        }
        return selectByRerank(question, candidates, config, requestTopK);
    }

    private List<Reranker.RankedChunk> selectByRerank(String question,
                                                      List<ScoredChunk> candidates,
                                                      AppConfigService.EffectiveConfig config,
                                                      Integer requestTopK) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        int topK = requestTopK == null || requestTopK <= 0
                ? config.topK()
                : Math.min(requestTopK, 20);
        List<Reranker.RankedChunk> ranked = reranker.rerank(question, candidates,
                config.semanticWeight(), config.lexicalWeight());
        if (log.isDebugEnabled()) {
            int limit = Math.min(10, ranked.size());
            for (int i = 0; i < limit; i++) {
                Reranker.RankedChunk item = ranked.get(i);
                log.debug("重排候选 #{} chunk={} section={} score={} semantic={} lexical={}",
                        i + 1, item.chunk().chunkIndex(), item.chunk().sectionTitle(),
                        round(item.score()), round(item.semanticScore()), round(item.lexicalScore()));
            }
        }
        List<Reranker.RankedChunk> filtered = new ArrayList<>();
        for (Reranker.RankedChunk item : ranked) {
            if (item.score() < config.minScore()) {
                continue;
            }
            filtered.add(item);
            if (filtered.size() >= topK) {
                break;
            }
        }
        return filtered;
    }

    private String buildUserPrompt(List<Reranker.RankedChunk> hits, String question,
                                   List<LlmClient.ChatMessage> history, int maxContextTokens) {
        int historyTokens = 0;
        for (LlmClient.ChatMessage message : history) {
            historyTokens += estimateTokens(message.content());
        }
        int budget = Math.max(300, maxContextTokens - estimateTokens(question) - historyTokens - 250);

        StringBuilder builder = new StringBuilder("资料：\n");
        int used = estimateTokens(builder.toString());
        int index = 1;
        for (Reranker.RankedChunk hit : hits) {
            ChunkVector chunk = hit.chunk();
            String block = "[" + index + "] 来源：" + chunk.fileName()
                    + (chunk.sectionTitle() == null || chunk.sectionTitle().isBlank()
                    ? "" : " / " + chunk.sectionTitle())
                    + " 第" + (chunk.chunkIndex() + 1) + "段\n"
                    + chunk.text() + "\n\n";
            int cost = estimateTokens(block);
            if (index > 1 && used + cost > budget) {
                break;
            }
            builder.append(block);
            used += cost;
            index++;
        }
        builder.append("用户问题：").append(question);
        if (log.isDebugEnabled()) {
            log.debug("上下文预算 {} tokens，实际使用 {} tokens，引用 {} 条切片",
                    budget, estimateTokens(builder.toString()), index - 1);
        }
        return builder.toString();
    }

    private static Map<String, String> promptBuiltins(String question, String appName,
                                                      String tenantId, String userId) {
        return Map.of(
                "question", question == null ? "" : question,
                "app_name", appName == null || appName.isBlank() ? "默认助手" : appName,
                "tenant", tenantId == null ? "" : tenantId,
                "user", userId == null ? "" : userId,
                "current_date", LocalDate.now().toString());
    }

    private static String memoryKey(String tenantId, String userId, String sessionId) {
        return tenantId + ":" + userId + ":" + sessionId;
    }

    private static boolean isRefused(String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String normalized = answer.replaceAll("[\\s，。！？；：,.!?;:]", "");
        return normalized.contains(REFUSED_MARK);
    }

    private static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                cjk++;
            } else {
                other++;
            }
        }
        return cjk + (other + 3) / 4;
    }

    private static double round(double value) {
        return Math.round(value * 10000D) / 10000D;
    }

    private static String preview(String text, int maxLength) {
        String oneLine = text.replaceAll("\\s+", " ");
        return oneLine.length() <= maxLength ? oneLine : oneLine.substring(0, maxLength) + "...";
    }
}
