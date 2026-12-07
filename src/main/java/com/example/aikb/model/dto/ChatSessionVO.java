package com.example.aikb.model.dto;

import com.example.aikb.model.entity.ChatSession;

import java.time.LocalDateTime;

/** 会话列表项：列表页只需要摘要，不带消息正文。 */
public record ChatSessionVO(Long id, String sessionId, String title, String lastMessage,
                            Integer messageCount, LocalDateTime createTime, LocalDateTime updateTime) {

    public static ChatSessionVO of(ChatSession session) {
        return new ChatSessionVO(session.getId(), session.getSessionId(), session.getTitle(),
                session.getLastMessage(), session.getMessageCount(),
                session.getCreateTime(), session.getUpdateTime());
    }
}
