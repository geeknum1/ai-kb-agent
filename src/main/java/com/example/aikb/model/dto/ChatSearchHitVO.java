package com.example.aikb.model.dto;

import com.example.aikb.model.entity.ChatMessage;
import com.example.aikb.model.entity.ChatSession;

import java.time.LocalDateTime;

/**
 * 消息级搜索命中：一条消息 + 它所属的会话 + 截取后的上下文片段。
 *
 * <p>片段只保留关键词前后一小段，避免把整段回答塞进列表；前端按关键词高亮。</p>
 */
public record ChatSearchHitVO(Long messageId, String sessionId, String sessionTitle, String role,
                              String intent, String snippet, LocalDateTime createTime) {

    private static final int BEFORE = 24;
    private static final int AFTER = 60;

    public static ChatSearchHitVO of(ChatMessage message, ChatSession session, String keyword) {
        return new ChatSearchHitVO(message.getId(), message.getSessionId(),
                session == null ? null : session.getTitle(), message.getRole(), message.getIntent(),
                snippet(message.getContent(), keyword), message.getCreateTime());
    }

    static String snippet(String content, String keyword) {
        if (content == null || content.isBlank()) {
            return "";
        }
        String flat = content.replaceAll("\\s+", " ").trim();
        int at = keyword == null || keyword.isBlank() ? -1 : flat.toLowerCase().indexOf(keyword.toLowerCase());
        if (at < 0) {
            return flat.length() <= BEFORE + AFTER ? flat : flat.substring(0, BEFORE + AFTER) + "…";
        }
        int start = Math.max(0, at - BEFORE);
        int end = Math.min(flat.length(), start + BEFORE + AFTER + keyword.length());
        return (start > 0 ? "…" : "") + flat.substring(start, end) + (end < flat.length() ? "…" : "");
    }
}
