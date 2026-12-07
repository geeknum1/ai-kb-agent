package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UserCreateRequest(
        @NotBlank(message = "用户名不能为空")
        @Size(max = 64, message = "用户名长度不能超过 64")
        String username,

        @NotBlank(message = "密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度需在 6-64 位之间")
        String password,

        @Size(max = 64, message = "显示名长度不能超过 64")
        String displayName,

        @NotBlank(message = "租户不能为空")
        @Size(max = 64, message = "租户长度不能超过 64")
        String tenantId,

        @NotBlank(message = "角色不能为空")
        String role,

        @Size(max = 64, message = "部门长度不能超过 64")
        String dept) {
}
