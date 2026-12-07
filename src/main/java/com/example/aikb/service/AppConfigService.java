package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.example.aikb.mapper.KbAppMapper;
import com.example.aikb.mapper.KbAppVersionMapper;
import com.example.aikb.model.dto.ApiKeyVO;
import com.example.aikb.model.dto.AppRequest;
import com.example.aikb.model.dto.AppVO;
import com.example.aikb.model.dto.AppVersionVO;
import com.example.aikb.model.entity.KbApp;
import com.example.aikb.model.entity.KbAppVersion;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 应用配置：prompt、模板变量、检索参数与绑定知识库外置到 kb_app，并保留 prompt 版本历史。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppConfigService {

    private final KbAppMapper kbAppMapper;
    private final KbAppVersionMapper kbAppVersionMapper;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;
    private final PromptTemplateRenderer promptTemplateRenderer;
    private final AuditService auditService;

    /** 解析后的生效配置，供检索链路直接使用。 */
    public record EffectiveConfig(Long appId, String appName, String systemPrompt,
                                  Map<String, String> promptVariables, int topK, double minScore,
                                  int recallTopN, boolean hybridEnabled, double semanticWeight,
                                  double lexicalWeight, List<Long> docIds, List<String> toolNames) {
    }

    public EffectiveConfig resolve(Long appId, String tenantId) {
        AiProperties.RagDefaults rag = aiProperties.getRag();
        if (appId == null) {
            return new EffectiveConfig(null, "默认助手", null, Map.of(), rag.getTopK(),
                    rag.getMinScore(), rag.getRecallTopN(), rag.isHybridEnabled(),
                    rag.getSemanticWeight(), rag.getLexicalWeight(), null, List.of());
        }
        KbApp app = kbAppMapper.selectById(appId);
        if (app == null || !tenantId.equals(app.getTenantId()) || Boolean.FALSE.equals(app.getStatus())) {
            throw new BizException(404, "应用不存在：" + appId);
        }
        List<Long> kbIds = parseKbIds(app.getKbIds());
        List<Long> docIds = null; // 知识库与文档归属独立 AI 服务，业务侧不再解析文档集合
        return new EffectiveConfig(
                app.getId(),
                app.getName(),
                app.getSystemPrompt(),
                readVariables(app.getPromptVariables()),
                app.getTopK() == null ? rag.getTopK() : app.getTopK(),
                app.getMinScore() == null ? rag.getMinScore() : app.getMinScore(),
                app.getRecallTopN() == null ? rag.getRecallTopN() : app.getRecallTopN(),
                app.getHybridEnabled() == null ? rag.isHybridEnabled() : app.getHybridEnabled(),
                app.getSemanticWeight() == null ? rag.getSemanticWeight() : app.getSemanticWeight(),
                app.getLexicalWeight() == null ? rag.getLexicalWeight() : app.getLexicalWeight(),
                docIds, parseToolNames(app.getToolNames()));
    }

    public List<AppVO> list(boolean includeDisabled) {
        String tenantId = AuthContext.require().tenantId();
        LambdaQueryWrapper<KbApp> wrapper = new LambdaQueryWrapper<KbApp>()
                .eq(KbApp::getTenantId, tenantId);
        if (!includeDisabled) {
            wrapper.eq(KbApp::getStatus, true);
        }
        wrapper.orderByDesc(KbApp::getId);
        return kbAppMapper.selectList(wrapper).stream().map(app -> toVO(app, false)).toList();
    }

    public AppVO get(Long id) {
        return toVO(requireOwned(id), false);
    }

    @Transactional
    public AppVO create(AppRequest request) {
        requireAdmin();
        String tenantId = AuthContext.require().tenantId();
        validateWeights(request);
        validateKbIds(request.kbIds());
        validateName(request.name(), tenantId, null);

        KbApp app = new KbApp();
        apply(app, request);
        app.setApiKey(UUID.randomUUID().toString().replace("-", ""));
        app.setTenantId(tenantId);
        app.setStatus(true);
        app.setVersion(1);
        app.setCreateTime(LocalDateTime.now());
        app.setUpdateTime(LocalDateTime.now());
        kbAppMapper.insert(app);
        saveVersion(app);
        auditService.record(AuditService.APP_CREATE, "app:" + app.getId(), "name=" + app.getName(), true);
        return toVO(app, true);
    }

    @Transactional
    public AppVO update(Long id, AppRequest request) {
        requireAdmin();
        KbApp app = requireOwned(id);
        validateWeights(request);
        validateKbIds(request.kbIds());
        validateName(request.name(), app.getTenantId(), id);

        String oldPrompt = nullSafe(app.getSystemPrompt());
        String oldVariables = nullSafe(app.getPromptVariables());
        apply(app, request);
        boolean promptChanged = !oldPrompt.equals(nullSafe(app.getSystemPrompt()))
                || !oldVariables.equals(nullSafe(app.getPromptVariables()));
        if (promptChanged) {
            app.setVersion((app.getVersion() == null ? 1 : app.getVersion()) + 1);
        }
        app.setUpdateTime(LocalDateTime.now());
        kbAppMapper.updateById(app);
        if (promptChanged) {
            saveVersion(app);
        }
        auditService.record(AuditService.APP_UPDATE, "app:" + app.getId(),
                "name=" + app.getName() + ", version=" + app.getVersion(), true);
        return toVO(app, false);
    }

    @Transactional
    public AppVO updateStatus(Long id, boolean enabled) {
        requireAdmin();
        KbApp app = requireOwned(id);
        app.setStatus(enabled);
        app.setUpdateTime(LocalDateTime.now());
        kbAppMapper.updateById(app);
        auditService.record(AuditService.APP_STATUS_CHANGE, "app:" + app.getId(),
                "enabled=" + enabled, true);
        return toVO(app, false);
    }

    @Transactional
    public void delete(Long id) {
        requireAdmin();
        KbApp app = requireOwned(id);
        app.setStatus(false);
        app.setUpdateTime(LocalDateTime.now());
        kbAppMapper.updateById(app);
        auditService.record(AuditService.APP_DELETE, "app:" + app.getId(), "name=" + app.getName(), true);
    }

    @Transactional
    public ApiKeyVO rotateApiKey(Long id) {
        requireAdmin();
        KbApp app = requireOwned(id);
        String apiKey = UUID.randomUUID().toString().replace("-", "");
        app.setApiKey(apiKey);
        app.setUpdateTime(LocalDateTime.now());
        kbAppMapper.updateById(app);
        auditService.record(AuditService.APP_ROTATE_KEY, "app:" + app.getId(), "name=" + app.getName(), true);
        return new ApiKeyVO(app.getId(), apiKey);
    }

    public List<AppVersionVO> listVersions(Long appId) {
        requireOwned(appId);
        return kbAppVersionMapper.selectList(new LambdaQueryWrapper<KbAppVersion>()
                        .eq(KbAppVersion::getAppId, appId)
                        .orderByDesc(KbAppVersion::getVersion))
                .stream()
                .map(item -> new AppVersionVO(item.getVersion(), item.getSystemPrompt(),
                        readVariables(item.getPromptVariables()), item.getCreatedBy(), item.getCreateTime()))
                .toList();
    }

    @Transactional
    public AppVO restoreVersion(Long appId, Integer version) {
        requireAdmin();
        KbApp app = requireOwned(appId);
        KbAppVersion snapshot = kbAppVersionMapper.selectOne(new LambdaQueryWrapper<KbAppVersion>()
                .eq(KbAppVersion::getAppId, appId)
                .eq(KbAppVersion::getVersion, version)
                .last("LIMIT 1"));
        if (snapshot == null) {
            throw new BizException(404, "版本不存在：" + version);
        }
        app.setSystemPrompt(snapshot.getSystemPrompt());
        app.setPromptVariables(snapshot.getPromptVariables());
        app.setVersion((app.getVersion() == null ? 1 : app.getVersion()) + 1);
        app.setUpdateTime(LocalDateTime.now());
        kbAppMapper.updateById(app);
        saveVersion(app);
        auditService.record(AuditService.APP_UPDATE, "app:" + app.getId(),
                "restore version=" + version + ", new=" + app.getVersion(), true);
        return toVO(app, false);
    }

    private KbApp requireOwned(Long id) {
        KbApp app = kbAppMapper.selectById(id);
        if (app == null) {
            throw new BizException(404, "应用不存在：" + id);
        }
        if (!AuthContext.require().tenantId().equals(app.getTenantId())) {
            throw new BizException(404, "应用不存在：" + id);
        }
        return app;
    }

    private void apply(KbApp app, AppRequest request) {
        AiProperties.RagDefaults rag = aiProperties.getRag();
        app.setName(request.name().trim());
        app.setDescription(request.description());
        app.setSystemPrompt(request.systemPrompt());
        Map<String, String> variables = sanitizeVariables(request.promptVariables());
        Set<String> unknown = promptTemplateRenderer.unknownVariables(request.systemPrompt(), variables.keySet());
        if (!unknown.isEmpty()) {
            throw new BizException(400, "Prompt 中存在未定义变量：" + String.join("、", unknown));
        }
        app.setPromptVariables(writeVariables(variables));
        app.setTopK(request.topK() == null ? rag.getTopK() : request.topK());
        app.setMinScore(request.minScore() == null ? rag.getMinScore() : request.minScore());
        app.setRecallTopN(request.recallTopN() == null ? rag.getRecallTopN() : request.recallTopN());
        app.setHybridEnabled(request.hybridEnabled() == null ? rag.isHybridEnabled() : request.hybridEnabled());
        app.setSemanticWeight(request.semanticWeight() == null ? rag.getSemanticWeight() : request.semanticWeight());
        app.setLexicalWeight(request.lexicalWeight() == null ? rag.getLexicalWeight() : request.lexicalWeight());
        app.setKbIds(request.kbIds() == null || request.kbIds().isEmpty() ? null : joinKbIds(request.kbIds()));
        app.setToolNames(request.toolNames() == null || request.toolNames().isEmpty()
                ? null : String.join(",", request.toolNames()));
        app.setDailyRequestLimit(normalizeLimit(request.dailyRequestLimit()));
        app.setDailyTokenLimit(normalizeLimit(request.dailyTokenLimit()));
    }

    private void saveVersion(KbApp app) {
        KbAppVersion entity = new KbAppVersion();
        entity.setAppId(app.getId());
        entity.setVersion(app.getVersion() == null ? 1 : app.getVersion());
        entity.setSystemPrompt(app.getSystemPrompt());
        entity.setPromptVariables(app.getPromptVariables());
        entity.setCreatedBy(AuthContext.require().username());
        entity.setCreateTime(LocalDateTime.now());
        kbAppVersionMapper.insert(entity);
    }

    private Map<String, String> sanitizeVariables(Map<String, String> variables) {
        if (variables == null || variables.isEmpty()) {
            return Map.of();
        }
        if (variables.size() > 50) {
            throw new BizException(400, "Prompt 变量个数不能超过 50");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            if (!key.matches("[A-Za-z_][A-Za-z0-9_]{0,63}")) {
                throw new BizException(400, "变量名不合法：" + entry.getKey());
            }
            if (PromptTemplateRenderer.BUILTIN_VARIABLES.contains(key)) {
                throw new BizException(400, "变量名与内置变量冲突：" + key);
            }
            String value = entry.getValue() == null ? "" : entry.getValue();
            if (value.length() > 500) {
                throw new BizException(400, "变量值过长：" + key);
            }
            result.put(key, value);
        }
        return result;
    }

    private String writeVariables(Map<String, String> variables) {
        if (variables == null || variables.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(variables);
        } catch (JsonProcessingException e) {
            throw new BizException(400, "Prompt 变量格式不合法");
        }
    }

    private Map<String, String> readVariables(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (JsonProcessingException e) {
            log.warn("Prompt 变量解析失败：{}", e.getMessage());
            return Map.of();
        }
    }

    private static Integer normalizeLimit(Integer value) {
        if (value == null || value <= 0) {
            return null;
        }
        return value;
    }

    private void validateWeights(AppRequest request) {
        double semantic = request.semanticWeight() == null ? 0.45D : request.semanticWeight();
        double lexical = request.lexicalWeight() == null ? 0.55D : request.lexicalWeight();
        if (semantic + lexical <= 0) {
            throw new BizException(400, "语义权重与词面权重不能同时为 0");
        }
    }

    private void validateKbIds(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return;
        }
        for (Long kbId : kbIds) {
            // 知识库归属独立 AI 服务，业务侧不做本地归属校验，由 AI 服务返回 403/404
        }
    }

    private void validateName(String name, String tenantId, Long excludeId) {
        LambdaQueryWrapper<KbApp> wrapper = new LambdaQueryWrapper<KbApp>()
                .eq(KbApp::getTenantId, tenantId)
                .eq(KbApp::getName, name.trim());
        if (excludeId != null) {
            wrapper.ne(KbApp::getId, excludeId);
        }
        Long exists = kbAppMapper.selectCount(wrapper);
        if (exists != null && exists > 0) {
            throw new BizException(400, "应用名称已存在：" + name);
        }
    }

    private AppVO toVO(KbApp app, boolean revealKey) {
        return new AppVO(app.getId(), app.getName(), app.getDescription(), app.getSystemPrompt(),
                readVariables(app.getPromptVariables()), app.getVersion() == null ? 1 : app.getVersion(),
                app.getTopK(), app.getMinScore(), app.getRecallTopN(), app.getHybridEnabled(),
                app.getSemanticWeight(), app.getLexicalWeight(), parseKbIds(app.getKbIds()),
                parseToolNames(app.getToolNames()),
                app.getDailyRequestLimit(), app.getDailyTokenLimit(),
                revealKey ? app.getApiKey() : maskKey(app.getApiKey()),
                app.getTenantId(), app.getStatus(), app.getCreateTime());
    }

    private static List<String> parseToolNames(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String maskKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        if (apiKey.length() <= 10) {
            return "****";
        }
        return apiKey.substring(0, 6) + "****" + apiKey.substring(apiKey.length() - 4);
    }

    private static List<Long> parseKbIds(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .map(Long::valueOf)
                .toList();
    }

    private static String joinKbIds(List<Long> kbIds) {
        return kbIds.stream().distinct().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse(null);
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private void requireAdmin() {
        if (!AuthContext.require().isAdmin()) {
            throw new BizException(403, "需要管理员权限");
        }
    }
}
