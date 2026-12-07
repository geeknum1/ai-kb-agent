package com.example.aikb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 独立 AI 服务（RAG + Agent）的接入配置。业务系统只保存调用地址与内部令牌，
 * 不感知向量库、模型与切片策略。
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai.service")
public class AiServiceProperties {

    /** AI 服务地址，例如 http://ai-kb-service:8081 */
    private String baseUrl = "http://127.0.0.1:8081";

    /** 内部服务令牌，必须与 AI 服务 ai.internal.service-token 一致 */
    private String token = "";

    private int connectTimeoutMs = 3000;

    private int readTimeoutMs = 180000;
}