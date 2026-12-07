package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UserUpdateRequest(
        @Size(max = 64, message = "显示名长度不能超过 64")
        String displayName,

        @NotBlank(message = "角色不能为空")
        String role,

        @NotBlank(message = "租户不能为空")
        @Size(max = 64, message = "租户长度不能超过 64")
        String tenantId,

        @Size(max = 64, message = "部门长度不能超过 64")
        String dept) {
}
