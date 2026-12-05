package com.example.aikb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    /** OpenAI 兼容接口地址，例如 https://api.deepseek.com */
    private String baseUrl;
    private String apiKey;
    private String chatModel;
    private int timeoutSeconds = 30;
    private int maxRetries = 2;

    private Embedding embedding = new Embedding();
    private Rag rag = new Rag();
    private Protection protection = new Protection();
    private Quota quota = new Quota();
    private Cost cost = new Cost();
    private Vector vector = new Vector();
    private Ocr ocr = new Ocr();
    private OpenApi openApi = new OpenApi();

    @Data
    public static class Vector {
        /** memory=进程内索引；milvus=Milvus；pgvector=PostgreSQL pgvector */
        private String store = "memory";
        private Milvus milvus = new Milvus();
        private PgVector pgvector = new PgVector();
    }

    @Data
    public static class Milvus {
        private String uri = "http://127.0.0.1:19530";
        private String token;
        private String collection = "ai_kb_chunks";
    }

    @Data
    public static class PgVector {
        private String url = "jdbc:postgresql://127.0.0.1:5432/ai_kb";
        private String username = "kb_user";
        private String password = "kb123456";
        private String table = "ai_kb_chunks";
    }

    @Data
    public static class Ocr {
        /** 是否启用 OCR（图片与扫描 PDF） */
        private boolean enabled = true;
        /** 本地 OCR 服务地址，约定 POST multipart file，返回 {"text": "..."} */
        private String endpoint = "http://127.0.0.1:8089/ocr";
        private int connectTimeoutSeconds = 3;
        private int readTimeoutSeconds = 60;
        /** PDF 文本少于该字符数时视为扫描件并尝试 OCR */
        private int pdfMinTextLength = 50;
        /** 扫描 PDF 最多识别页数 */
        private int pdfMaxPages = 30;
        /** PDF 页面渲染 DPI */
        private float pdfRenderDpi = 150F;
    }

    @Data
    public static class OpenApi {
        /** 每个应用每分钟最大请求数，小于等于 0 表示不限制 */
        private int rateLimitPerMinute = 60;
    }

    @Data
    public static class Protection {
        /** 连续失败多少次后打开熔断 */
        private int failureThreshold = 5;
        /** 熔断持续秒数，期间直接降级 */
        private int openSeconds = 30;
    }

    @Data
    public static class Quota {
        private boolean enabled = true;
        /** 单用户每日请求次数上限 */
        private int dailyRequestLimit = 200;
        /** 单用户每日 Token 上限 */
        private int dailyTokenLimit = 200000;
    }

    @Data
    public static class Cost {
        /** 每千 prompt token 的估算费用（元） */
        private double promptPer1k = 0.001D;
        /** 每千 completion token 的估算费用（元） */
        private double completionPer1k = 0.002D;
    }

    @Data
    public static class Rerank {
        /** local=本地 BM25 融合；http=远程重排服务 */
        private String provider = "local";
        /** 远程重排地址，POST {query, documents:[...]}，返回 {results:[{index, score}]} */
        private String endpoint;
        private int timeoutSeconds = 5;
        private int maxDocuments = 50;
    }

    @Data
    public static class Embedding {
        /** local=本地哈希向量；openai=调用 OpenAI 兼容 Embedding 接口 */
        private String mode = "local";
        private int dimension = 512;
        private String baseUrl;
        private String apiKey;
        private String model;
    }

    @Data
    public static class Rag {
        /** semantic=按标题/段落切分；fixed=固定长度 */
        private String chunkStrategy = "semantic";
        private int chunkSize = 400;
        private int chunkOverlap = 80;
        private int minChunkLength = 20;
        /** 粗召回条数 */
        private int recallTopN = 50;
        /** 混合检索：向量召回 + BM25 关键词召回 */
        private boolean hybridEnabled = true;
        /** 融合权重：语义分 */
        private double semanticWeight = 0.45D;
        /** 融合权重：词面分 */
        private double lexicalWeight = 0.55D;
        private Rerank rerank = new Rerank();
        /** 知识库切片数不超过该值时，对全量切片重排，避免向量粗召回漏掉关键片段 */
        private int rerankFullScanThreshold = 1000;
        /** 重排后进入 Prompt 的条数 */
        private int topK = 5;
        /** 重排融合分的阈值，低于该值视为不相关 */
        private double minScore = 0.2D;
        /** 文档级聚焦权重：0 关闭；越大越偏向「整篇相关」的文档 */
        private double docFocusWeight = 0.35D;
        /** 相对分数截断：只保留不低于首位分数该比例的条目；0 关闭 */
        private double scoreCutoffRatio = 0.80D;
        /** 文档锚定：锚文档至少占用的槽位数（<=0 或 >=topK 关闭） */
        private int docAnchorQuota = 4;
        /** 文档锚定置信门槛：首位切片分须比其它文档最高分高出该比例才锚定（0 不做门槛） */
        private double docAnchorMinGap = 0.05D;
        /** 单次请求上下文预算（Token） */
        private int maxContextTokens = 3000;
        /** 保留的最近对话轮数 */
        private int memoryMaxTurns = 6;
        /** 历史超长时是否让模型压缩摘要 */
        private boolean memorySummaryEnabled = true;
    }
}
