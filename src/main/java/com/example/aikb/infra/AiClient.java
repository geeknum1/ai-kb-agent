package com.example.aikb.infra;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.config.AiServiceProperties;
import com.example.aikb.model.dto.AgentChatRequest;
import com.example.aikb.model.dto.AgentChatResponse;
import com.example.aikb.model.dto.AskRequest;
import com.example.aikb.model.dto.AskResponse;
import com.example.aikb.model.dto.ChunkStatusRequest;
import com.example.aikb.model.dto.ChunkUpdateRequest;
import com.example.aikb.model.dto.ChunkVO;
import com.example.aikb.model.dto.DocVO;
import com.example.aikb.model.dto.HitTestRequest;
import com.example.aikb.model.dto.HitTestVO;
import com.example.aikb.model.dto.KnowledgeBaseRequest;
import com.example.aikb.model.dto.KnowledgeBaseVO;
import com.example.aikb.model.dto.UnifiedChatRequest;
import com.example.aikb.service.TraceSpanService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 业务系统访问独立 AI 服务的唯一出口。
 *
 * <p>调用约定：同步 HTTP + {@code X-Service-Token} 内部令牌，并把当前登录用户上下文
 * 以请求头透传给 AI 服务（AI 侧据此做文档级权限过滤与审计）。</p>
 *
 * <p>注意：HTTP 头只允许 ASCII，因此只透传 username / tenantId / role / dept，
 * 中文显示名不参与传输。</p>
 *
 * <p>每一次出站调用都会记一个 {@code ai.<label>} span，用于在 trace 时间线里
 * 区分"业务自己慢"还是"AI 侧慢"。</p>
 */
@Slf4j
@Component
public class AiClient {

    private final RestClient http;
    private final AiServiceProperties props;
    private final ObjectMapper mapper;
    private final TraceSpanService trace;

    public AiClient(RestClient.Builder builder, AiServiceProperties props, ObjectMapper mapper,
                    TraceSpanService trace) {
        this.props = props;
        this.mapper = mapper;
        this.trace = trace;
        this.http = builder.baseUrl(props.getBaseUrl()).build();
    }

    // ---------------- 问答 ----------------

    public AskResponse ask(AskRequest request) {
        JsonNode data = exchange("ask", () -> http.post()
                .uri("/api/chat/ask")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class));
        return mapper.convertValue(data, AskResponse.class);
    }

    /** SSE 原样直通：把 AI 服务的事件流按字节转发给浏览器，不在业务侧二次编码。 */
    public AgentChatResponse agentChat(AgentChatRequest request) {
        JsonNode data = exchange("agent", () -> http.post()
                .uri("/api/agent/chat")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class));
        return mapper.convertValue(data, AgentChatResponse.class);
    }

    public void streamAgentChat(AgentChatRequest request, HttpServletResponse response) {
        stream("agent/stream", "/api/agent/chat/stream", request, response);
    }

    /** 统一问答（同步兜底）：AI 服务按意图走 RAG 或 Agent，返回同一结构。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> unifiedAsk(UnifiedChatRequest request) {
        JsonNode data = exchange("unified", () -> http.post()
                .uri("/api/chat/unified/ask")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class));
        return mapper.convertValue(data, Map.class);
    }

    public void streamUnified(UnifiedChatRequest request, HttpServletResponse response) {
        stream("unified/stream", "/api/chat/unified/ask/stream", request, response, null);
    }

    /**
     * 同上，但把转发的字节旁路一份给 {@code tap}，供业务侧落会话历史。
     * 传字节而不是字符串，避免多字节中文在分片边界被截断。
     */
    public void streamUnified(UnifiedChatRequest request, HttpServletResponse response,
                              java.util.function.Consumer<byte[]> tap) {
        stream("unified/stream", "/api/chat/unified/ask/stream", request, response, tap);
    }

    /** 清空某会话在 AI 侧的对话记忆（闲聊 / 知识问答 / 业务 Agent 三份）。 */
    public void resetMemory(String sessionId) {
        exchange("memory/reset", () -> http.post()
                .uri("/api/chat/unified/session/reset")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("sessionId", sessionId))
                .retrieve()
                .body(JsonNode.class));
    }

    /** 用业务侧历史回填 AI 侧会话记忆，让历史会话可以继续追问。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> seedMemory(String sessionId, java.util.List<java.util.Map<String, String>> messages) {
        JsonNode data = exchange("memory/seed", () -> http.post()
                .uri("/api/chat/unified/session/seed")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("sessionId", sessionId, "messages", messages))
                .retrieve()
                .body(JsonNode.class));
        return mapper.convertValue(data, Map.class);
    }

    /**
     * 今日模型调用统计：明细落在 AI 服务库（llm_usage_log），
     * 拆分后业务侧不再持有该表，这里按读路径代理给运营统计页。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> todayStats() {
        JsonNode data = exchange("stats", () -> http.get()
                .uri("/api/admin/stats/today")
                .headers(h -> h.addAll(headers()))
                .retrieve()
                .body(JsonNode.class));
        return mapper.convertValue(data, Map.class);
    }

    private void stream(String label, String path, Object body, HttpServletResponse response) {
        stream(label, path, body, response, null);
    }

    private void stream(String label, String path, Object body, HttpServletResponse response,
                        java.util.function.Consumer<byte[]> tap) {
        AuthUser user = AuthContext.require();
        long start = System.currentTimeMillis();
        boolean success = false;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create(props.getBaseUrl() + path).toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(props.getConnectTimeoutMs());
            conn.setReadTimeout(props.getReadTimeoutMs());
            conn.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
            conn.setRequestProperty("Accept", MediaType.TEXT_EVENT_STREAM_VALUE);
            conn.setRequestProperty("X-Service-Token", props.getToken());
            String traceId = org.slf4j.MDC.get("requestId");
            if (traceId != null && !traceId.isBlank()) {
                conn.setRequestProperty("X-Trace-Id", traceId);
            }
            conn.setRequestProperty("X-User-Id", String.valueOf(user.userId()));
            conn.setRequestProperty("X-Username", safe(user.username()));
            conn.setRequestProperty("X-Tenant-Id", safe(user.tenantId()));
            conn.setRequestProperty("X-Role", safe(user.role()));
            if (user.dept() != null && !user.dept().isBlank()) {
                conn.setRequestProperty("X-Dept", user.dept());
            }
            try (OutputStream out = conn.getOutputStream()) {
                out.write(mapper.writeValueAsBytes(body));
                out.flush();
            }
            int status = conn.getResponseCode();
            if (status != 200) {
                throw new BizException(502, "AI 服务流式接口不可用，HTTP " + status);
            }
            response.setStatus(200);
            response.setContentType("text/event-stream;charset=UTF-8");
            response.setHeader("Cache-Control", "no-cache");
            response.setHeader("X-Accel-Buffering", "no");
            try (InputStream in = conn.getInputStream(); OutputStream out = response.getOutputStream()) {
                byte[] buf = new byte[1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                    if (tap != null) {
                        tap.accept(java.util.Arrays.copyOf(buf, n));
                    }
                }
            }
            success = true;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("AI 服务流式调用失败: {}", e.getMessage());
            throw new BizException(503, "AI 服务暂时不可用：" + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
            trace.recordCurrent("ai." + label, start, System.currentTimeMillis() - start, success, "stream");
        }
    }

    /** SSE 原样直通：把 AI 服务的事件流按字节转发给浏览器，不在业务侧二次编码。 */
    public void streamAsk(AskRequest request, HttpServletResponse response) {
        stream("ask/stream", "/api/chat/ask/stream", request, response);
    }

    // ---------------- 文档 ----------------

    public DocVO upload(MultipartFile file, Long kbId) {
        final byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BizException(400, "读取上传文件失败：" + e.getMessage());
        }
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return file.getOriginalFilename();
            }
        });
        if (kbId != null) {
            form.add("kbId", String.valueOf(kbId));
        }
        JsonNode data = exchange("doc.upload", () -> http.post()
                .uri("/api/doc/upload")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(form)
                .retrieve()
                .body(JsonNode.class));
        return mapper.convertValue(data, DocVO.class);
    }

    public List<DocVO> listDocs(Long kbId) {
        String uri = kbId == null ? "/api/doc/list" : "/api/doc/list?kbId=" + kbId;
        JsonNode data = exchange("doc.list", () -> http.get().uri(uri)
                .headers(h -> h.addAll(headers())).retrieve().body(JsonNode.class));
        return mapper.convertValue(data, mapper.getTypeFactory().constructCollectionType(List.class, DocVO.class));
    }

    public List<ChunkVO> listChunks(Long docId) {
        JsonNode data = exchange("doc.chunks", () -> http.get().uri("/api/doc/" + docId + "/chunks")
                .headers(h -> h.addAll(headers())).retrieve().body(JsonNode.class));
        return mapper.convertValue(data, mapper.getTypeFactory().constructCollectionType(List.class, ChunkVO.class));
    }

    public DocVO reparse(Long docId) {
        JsonNode data = exchange("doc.reparse", () -> http.post().uri("/api/doc/" + docId + "/reparse")
                .headers(h -> h.addAll(headers())).retrieve().body(JsonNode.class));
        return mapper.convertValue(data, DocVO.class);
    }

    public ChunkVO updateChunk(Long chunkId, ChunkUpdateRequest request) {
        JsonNode data = exchange("chunk.update", () -> http.put().uri("/api/doc/chunk/" + chunkId)
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(JsonNode.class));
        return mapper.convertValue(data, ChunkVO.class);
    }

    public ChunkVO updateChunkStatus(Long chunkId, ChunkStatusRequest request) {
        JsonNode data = exchange("chunk.status", () -> http.put().uri("/api/doc/chunk/" + chunkId + "/status")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(JsonNode.class));
        return mapper.convertValue(data, ChunkVO.class);
    }

    public void deleteDoc(Long docId) {
        exchange("doc.delete", () -> http.delete().uri("/api/doc/" + docId)
                .headers(h -> h.addAll(headers())).retrieve().body(JsonNode.class));
    }

    // ---------------- 知识库 ----------------

    public List<KnowledgeBaseVO> listKnowledgeBases() {
        JsonNode data = exchange("kb.list", () -> http.get().uri("/api/kb")
                .headers(h -> h.addAll(headers())).retrieve().body(JsonNode.class));
        return mapper.convertValue(data, mapper.getTypeFactory().constructCollectionType(List.class, KnowledgeBaseVO.class));
    }

    public KnowledgeBaseVO createKnowledgeBase(KnowledgeBaseRequest request) {
        JsonNode data = exchange("kb.create", () -> http.post().uri("/api/kb")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(JsonNode.class));
        return mapper.convertValue(data, KnowledgeBaseVO.class);
    }

    public KnowledgeBaseVO updateKnowledgeBase(Long id, KnowledgeBaseRequest request) {
        JsonNode data = exchange("kb.update", () -> http.put().uri("/api/kb/" + id)
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(JsonNode.class));
        return mapper.convertValue(data, KnowledgeBaseVO.class);
    }

    public void deleteKnowledgeBase(Long id) {
        exchange("kb.delete", () -> http.delete().uri("/api/kb/" + id)
                .headers(h -> h.addAll(headers())).retrieve().body(JsonNode.class));
    }

    // ---------------- 命中测试 ----------------

    public List<HitTestVO> hitTest(HitTestRequest request) {
        JsonNode data = exchange("hit-test", () -> http.post().uri("/api/hit-test")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(JsonNode.class));
        return mapper.convertValue(data, mapper.getTypeFactory().constructCollectionType(List.class, HitTestVO.class));
    }

    public List<HitTestVO> hitTestInKb(Long kbId, HitTestRequest request) {
        JsonNode data = exchange("hit-test.kb", () -> http.post().uri("/api/kb/" + kbId + "/hit-test")
                .headers(h -> h.addAll(headers()))
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(JsonNode.class));
        return mapper.convertValue(data, mapper.getTypeFactory().constructCollectionType(List.class, HitTestVO.class));
    }

    // ---------------- 内部实现 ----------------

    private HttpHeaders headers() {
        AuthUser user = AuthContext.require();
        HttpHeaders h = new HttpHeaders();
        h.set("X-Service-Token", props.getToken());
        String traceId = org.slf4j.MDC.get("requestId");
        if (traceId != null && !traceId.isBlank()) {
            h.set("X-Trace-Id", traceId);
        }
        h.set("X-User-Id", String.valueOf(user.userId()));
        h.set("X-Username", safe(user.username()));
        h.set("X-Tenant-Id", safe(user.tenantId()));
        h.set("X-Role", safe(user.role()));
        if (user.dept() != null && !user.dept().isBlank()) {
            h.set("X-Dept", user.dept());
        }
        return h;
    }

    private JsonNode exchange(String label, Supplier<JsonNode> call) {
        long start = System.currentTimeMillis();
        boolean success = false;
        try {
            JsonNode root = call.get();
            if (root == null) {
                throw new BizException(502, "AI 服务返回空响应");
            }
            int code = root.path("code").asInt(200);
            if (code != 200) {
                throw new BizException(code, root.path("message").asText("AI 服务返回错误"));
            }
            success = true;
            return root.path("data");
        } catch (RestClientResponseException e) {
            throw new BizException(e.getStatusCode().value(), extractMessage(e.getResponseBodyAsString()));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("调用 AI 服务失败: {}", e.getMessage());
            throw new BizException(503, "AI 服务暂时不可用：" + e.getMessage());
        } finally {
            trace.recordCurrent("ai." + label, start, System.currentTimeMillis() - start, success, null);
        }
    }

    private String extractMessage(String body) {
        try {
            return mapper.readTree(body).path("message").asText("AI 服务调用失败");
        } catch (Exception e) {
            return "AI 服务调用失败";
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
