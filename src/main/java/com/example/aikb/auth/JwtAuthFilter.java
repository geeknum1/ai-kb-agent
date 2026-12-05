package com.example.aikb.auth;

import com.example.aikb.common.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 统一 JWT 鉴权：/api/** 除登录与健康检查外都必须携带 Authorization: Bearer &lt;token&gt;。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String USER_ID_MDC_KEY = "userId";

    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            return true;
        }
        return "OPTIONS".equalsIgnoreCase(request.getMethod())
                || "/api/ping".equals(path)
                || "/api/auth/login".equals(path)
                // 对外开放接口使用应用 API Key 鉴权，不走 JWT
                || path.startsWith("/api/open/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            unauthorized(response, "未登录，请先登录");
            return;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        try {
            AuthUser user = jwtService.parse(token);
            AuthContext.set(user);
            MDC.put(USER_ID_MDC_KEY, user.username());
            filterChain.doFilter(request, response);
        } catch (Exception e) {
            log.warn("JWT 校验失败：{}", e.getMessage());
            unauthorized(response, "登录已过期，请重新登录");
        } finally {
            AuthContext.clear();
            MDC.remove(USER_ID_MDC_KEY);
        }
    }

    private void unauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Result.fail(401, message)));
    }
}
