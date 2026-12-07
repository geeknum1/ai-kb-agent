package com.example.aikb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 业务系统侧剩余的 AI 相关配置。
 *
 * <p>拆分后模型、向量库、OCR、切片策略都不在业务系统，这里只保留三类：
 * 应用配置的默认取值（topK / 权重）、开放接口分钟级限流、租户配额默认值。
 * 真正的检索参数由 AI 服务自己持有。</p>
 */
@Data
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    private Quota quota = new Quota();
    private OpenApi openApi = new OpenApi();
    private RagDefaults rag = new RagDefaults();

    @Data
    public static class Quota {
        private boolean enabled = true;
        /** 单用户每日请求次数上限（ai_quota_policy 缺省时的兜底） */
        private int dailyRequestLimit = 200;
        /** 单用户每日 Token 上限 */
        private int dailyTokenLimit = 200000;
    }

    @Data
    public static class OpenApi {
        /** 每个应用每分钟最大请求数，小于等于 0 表示不限制 */
        private int rateLimitPerMinute = 60;
    }

    /** 应用（kb_app）新建时的默认检索参数，实际检索由 AI 服务执行 */
    @Data
    public static class RagDefaults {
        private int topK = 5;
        private double minScore = 0.2D;
        private int recallTopN = 50;
        private boolean hybridEnabled = true;
        private double semanticWeight = 0.45D;
        private double lexicalWeight = 0.55D;
    }
}
