package com.example.aikb.controller.internal;

import com.example.aikb.common.Result;
import com.example.aikb.service.AiQuotaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配额与用量对内接口：只给 AI 服务调用，走 /internal/** 共享令牌校验。
 *
 * <p>三个动作：check（调用前判额度）、report（调用后回填 Token）、snapshot（排障用）。
 * check 只读不占用，入口占额度由业务网关自己完成，避免两边重复计数。</p>
 */
@Slf4j
@RestController
@RequestMapping("/internal/quota")
@RequiredArgsConstructor
public class InternalQuotaController {

    private final AiQuotaService quotaService;

    @PostMapping("/check")
    public Result<Map<String, Object>> check(@RequestBody Map<String, Object> body) {
        String tenantId = str(body.get("tenantId"), "default");
        String userId = str(body.get("userId"), "anonymous");
        String scene = str(body.get("scene"), "unknown");
        AiQuotaService.Decision decision = quotaService.peek(tenantId, userId, scene);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("allowed", decision.allowed());
        data.put("reason", decision.reason());
        data.put("requests", decision.requests());
        data.put("tokens", decision.tokens());
        data.put("requestLimit", decision.quota().requestLimit());
        data.put("tokenLimit", decision.quota().tokenLimit());
        return Result.ok(data);
    }

    @PostMapping("/report")
    public Result<String> report(@RequestBody Map<String, Object> body) {
        String tenantId = str(body.get("tenantId"), "default");
        String userId = str(body.get("userId"), "anonymous");
        int promptTokens = intValue(body.get("promptTokens"));
        int completionTokens = intValue(body.get("completionTokens"));
        quotaService.report(tenantId, userId, promptTokens, completionTokens);
        log.info("用量回填 tenant={} user={} prompt={} completion={}", tenantId, userId,
                promptTokens, completionTokens);
        return Result.ok("ok");
    }

    @GetMapping("/snapshot")
    public Result<AiQuotaService.UsageView> snapshot(@RequestParam("tenantId") String tenantId,
                                                     @RequestParam("userId") String userId) {
        return Result.ok(quotaService.usageOf(tenantId, userId));
    }

    private static String str(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? fallback : text;
    }

    private static int intValue(Object value) {
        if (value == null) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(String.valueOf(value).trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
