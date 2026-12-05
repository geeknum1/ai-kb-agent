package com.example.aikb.config;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * 管理接口鉴权：JWT 角色为 ADMIN 放行；也兼容配置了 app.admin-token 时的 X-Admin-Token。
 */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    @Value("${app.admin-token:}")
    private String adminToken;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        AuthUser user = AuthContext.get();
        if (user != null && user.isAdmin()) {
            return true;
        }
        if (adminToken != null && !adminToken.isBlank()) {
            String provided = request.getHeader("X-Admin-Token");
            if (adminToken.equals(provided)) {
                return true;
            }
        }
        response.setStatus(user == null ? 401 : 403);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        String message = user == null ? "未登录或登录已过期" : "需要管理员权限";
        response.getWriter().write("{\"code\":" + response.getStatus()
                + ",\"message\":\"" + message + "\",\"data\":null}");
        return false;
    }
}
