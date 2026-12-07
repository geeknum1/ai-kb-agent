package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.dto.ChatSearchHitVO;
import com.example.aikb.model.dto.ChatSessionVO;
import com.example.aikb.model.entity.ChatMessage;
import com.example.aikb.service.ChatHistoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 会话历史：只暴露「本人 + 本租户」的会话，跨租户/跨用户一律查不到。
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatHistoryController {

    private final ChatHistoryService chatHistoryService;

    @GetMapping("/sessions")
    public Result<List<ChatSessionVO>> sessions(@RequestParam(value = "keyword", required = false) String keyword,
                                                @RequestParam(value = "limit", required = false) Integer limit) {
        var user = AuthContext.require();
        return Result.ok(chatHistoryService.sessions(user.tenantId(), user.username(), keyword,
                limit == null ? 50 : limit));
    }

    /** 消息级全文检索：跨全部会话搜正文，返回命中片段与所属会话。 */
    @GetMapping("/search")
    public Result<List<ChatSearchHitVO>> search(@RequestParam(value = "q", required = false) String q,
                                                @RequestParam(value = "limit", required = false) Integer limit) {
        var user = AuthContext.require();
        return Result.ok(chatHistoryService.search(user.tenantId(), user.username(), q,
                limit == null ? 30 : limit));
    }

    /** 清空本人全部会话历史，并回收 AI 侧短期记忆（记忆清理失败不影响删除结果）。 */
    @DeleteMapping("/sessions")
    public Result<Map<String, Object>> clearAll() {
        var user = AuthContext.require();
        List<String> sessionIds = chatHistoryService.clearAll(user.tenantId(), user.username());
        int cleared = chatHistoryService.purgeMemories(sessionIds);
        return Result.ok(Map.of("sessions", sessionIds.size(), "memoryCleared", cleared));
    }

    @GetMapping("/sessions/{sessionId}/messages")    public Result<List<ChatMessage>> messages(@PathVariable("sessionId") String sessionId,
                                              @RequestParam(value = "limit", required = false) Integer limit) {
        var user = AuthContext.require();
        return Result.ok(chatHistoryService.messages(user.tenantId(), user.username(), sessionId,
                limit == null ? 200 : limit));
    }

    /** 打开历史会话时调用：把库里最近几轮问答回填 AI 侧记忆，之后可以接着问。 */
    @PostMapping("/sessions/{sessionId}/resume")
    public Result<Map<String, Object>> resume(@PathVariable("sessionId") String sessionId) {
        var user = AuthContext.require();
        return Result.ok(chatHistoryService.resume(user.tenantId(), user.username(), sessionId));
    }

    @PutMapping("/sessions/{sessionId}")
    public Result<ChatSessionVO> rename(@PathVariable("sessionId") String sessionId,
                                        @RequestBody Map<String, String> body) {
        var user = AuthContext.require();
        String title = body == null ? null : body.get("title");
        if (title == null || title.isBlank()) {
            throw new com.example.aikb.common.BizException(400, "标题不能为空");
        }
        return Result.ok(chatHistoryService.rename(user.tenantId(), user.username(), sessionId, title));
    }

    @DeleteMapping("/sessions/{sessionId}")
    public Result<Map<String, Object>> delete(@PathVariable("sessionId") String sessionId) {
        var user = AuthContext.require();
        chatHistoryService.delete(user.tenantId(), user.username(), sessionId);
        return Result.ok(Map.of("sessionId", sessionId, "deleted", true));
    }
}
