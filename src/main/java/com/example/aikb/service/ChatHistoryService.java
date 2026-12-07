package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.mapper.ChatMessageMapper;
import com.example.aikb.mapper.ChatSessionMapper;
import com.example.aikb.model.entity.ChatMessage;
import com.example.aikb.model.entity.ChatSession;
import com.example.aikb.model.dto.ChatSessionVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话历史：Redis 存「模型短期记忆」，MySQL 存「可回看的历史」。
 *
 * <p>写入放在问答主链路之后，且异常只记日志不抛出——历史落库失败不能影响用户拿到回答。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatHistoryService {

    private static final int TITLE_MAX = 40;
    private static final int DIGEST_MAX = 120;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final com.example.aikb.infra.AiClient aiClient;

    /**
     * 续聊前重建 AI 侧记忆：从库里取最近若干条问答回填，换浏览器 / Redis 到期也能接着说。
     * 回填失败不影响打开历史（只是模型少了上下文），所以只记日志。
     */
    public java.util.Map<String, Object> resume(String tenantId, String userId, String sessionId) {
        List<ChatMessage> rows = messages(tenantId, userId, sessionId, 40);
        List<java.util.Map<String, String>> payload = new java.util.ArrayList<>();
        for (ChatMessage row : rows) {
            if (!StringUtils.hasText(row.getContent())) {
                continue;
            }
            payload.add(java.util.Map.of(
                    "role", "assistant".equalsIgnoreCase(row.getRole()) ? "assistant" : "user",
                    "content", row.getContent()));
        }
        try {
            return aiClient.seedMemory(sessionId, payload);
        } catch (RuntimeException e) {
            log.warn("会话记忆回填失败 session={}：{}", sessionId, e.getMessage());
            return java.util.Map.of("sessionId", sessionId, "seededTurns", 0);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void recordTurn(String tenantId, String userId, String sessionId,
                           String question, String answer, String intent, List<String> tools) {
        if (!StringUtils.hasText(tenantId) || !StringUtils.hasText(userId) || !StringUtils.hasText(sessionId)) {
            return;
        }
        try {
            ChatSession session = find(tenantId, userId, sessionId);
            boolean fresh = session == null;
            if (fresh) {
                session = new ChatSession();
                session.setSessionId(sessionId);
                session.setTenantId(tenantId);
                session.setUserId(userId);
                session.setTitle(shorten(question, TITLE_MAX));
                session.setMessageCount(0);
                session.setCreateTime(LocalDateTime.now());
                session.setUpdateTime(LocalDateTime.now());
                sessionMapper.insert(session);
            }
            append(tenantId, userId, sessionId, "user", question, intent, tools);
            if (StringUtils.hasText(answer)) {
                append(tenantId, userId, sessionId, "assistant", answer, intent, tools);
            }
            String digest = StringUtils.hasText(answer) ? answer : question;
            session.setLastMessage(shorten(digest, DIGEST_MAX));
            session.setMessageCount((session.getMessageCount() == null ? 0 : session.getMessageCount())
                    + (StringUtils.hasText(answer) ? 2 : 1));
            session.setUpdateTime(LocalDateTime.now());
            sessionMapper.updateById(session);
        } catch (RuntimeException e) {
            log.warn("会话历史写入失败 session={}：{}", sessionId, e.getMessage());
        }
    }

    public List<ChatSessionVO> sessions(String tenantId, String userId, String keyword, int limit) {
        int size = limit <= 0 ? 50 : Math.min(limit, 200);
        List<ChatSession> rows = sessionMapper.selectList(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getTenantId, tenantId)
                .eq(ChatSession::getUserId, userId)
                .and(StringUtils.hasText(keyword), w -> w.like(ChatSession::getTitle, keyword)
                        .or().like(ChatSession::getLastMessage, keyword))
                .orderByDesc(ChatSession::getUpdateTime)
                .last("limit " + size));
        return rows.stream().map(ChatSessionVO::of).toList();
    }

    public List<ChatMessage> messages(String tenantId, String userId, String sessionId, int limit) {
        int size = limit <= 0 ? 200 : Math.min(limit, 500);
        return messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getTenantId, tenantId)
                .eq(ChatMessage::getUserId, userId)
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getId)
                .last("limit " + size));
    }

    public ChatSessionVO rename(String tenantId, String userId, String sessionId, String title) {
        ChatSession session = find(tenantId, userId, sessionId);
        if (session == null) {
            throw new com.example.aikb.common.BizException(404, "会话不存在：" + sessionId);
        }
        session.setTitle(shorten(title, TITLE_MAX));
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.updateById(session);
        return ChatSessionVO.of(session);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String tenantId, String userId, String sessionId) {
        messageMapper.delete(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getTenantId, tenantId)
                .eq(ChatMessage::getUserId, userId)
                .eq(ChatMessage::getSessionId, sessionId));
        sessionMapper.delete(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getTenantId, tenantId)
                .eq(ChatSession::getUserId, userId)
                .eq(ChatSession::getSessionId, sessionId));
    }

    private void append(String tenantId, String userId, String sessionId, String role,
                        String content, String intent, List<String> tools) {
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setTenantId(tenantId);
        message.setUserId(userId);
        message.setRole(role);
        message.setContent(content);
        message.setIntent(intent);
        message.setToolNames(tools == null || tools.isEmpty() ? null : String.join(",", tools));
        message.setCreateTime(LocalDateTime.now());
        messageMapper.insert(message);
    }

    private ChatSession find(String tenantId, String userId, String sessionId) {
        return sessionMapper.selectOne(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getTenantId, tenantId)
                .eq(ChatSession::getUserId, userId)
                .eq(ChatSession::getSessionId, sessionId)
                .last("limit 1"));
    }

    private String shorten(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }
}
