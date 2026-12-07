package com.example.aikb.infra;

import com.example.aikb.config.AiServiceProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import org.slf4j.MDC;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * /internal/** 只允许 AI 服务携带共享令牌调用，浏览器与普通用户一律拒绝。
 * 这是业务系统对内的"工具回调"入口，与面向用户的 JWT 鉴权相互独立。
 */
@Component
@Order(1)
public class InternalServiceAuthFilter extends OncePerRequestFilter {

    private static final String HEADER = "X-Service-Token";

    private final AiServiceProperties properties;
    private final ObjectMapper mapper;

    public InternalServiceAuthFilter(AiServiceProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String configured = properties.getToken();
        String given = request.getHeader(HEADER);
        if (configured == null || configured.isBlank()) {
            reject(response, 503, "业务系统未配置内部服务令牌，拒绝所有内部调用");
            return;
        }
        if (given == null || !MessageDigest.isEqual(configured.getBytes(StandardCharsets.UTF_8),
                given.getBytes(StandardCharsets.UTF_8))) {
            reject(response, 401, "内部服务令牌无效");
            return;
        }
        String traceId = request.getHeader("X-Trace-Id");
        if (traceId != null && !traceId.isBlank()) {
            MDC.put("traceId", traceId);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove("traceId");
        }
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(mapper.writeValueAsString(Map.of(
                "code", status, "message", message, "data", "")));
    }
}