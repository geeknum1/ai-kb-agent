package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.model.dto.PageResult;
import com.example.aikb.model.dto.UserAdminVO;
import com.example.aikb.model.dto.UserCreateRequest;
import com.example.aikb.model.dto.UserPasswordResetRequest;
import com.example.aikb.model.dto.UserStatusRequest;
import com.example.aikb.model.dto.UserUpdateRequest;
import com.example.aikb.service.UserAdminService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号管理接口，统一由 AdminAuthInterceptor 做 ADMIN 鉴权。
 */
@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
public class UserAdminController {

    private final UserAdminService userAdminService;

    @GetMapping
    public Result<PageResult<UserAdminVO>> list(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) Integer status) {
        return Result.ok(userAdminService.page(page, size, keyword, tenantId, role, status));
    }

    @PostMapping
    public Result<UserAdminVO> create(@Valid @RequestBody UserCreateRequest request) {
        return Result.ok(userAdminService.create(request));
    }

    @PutMapping("/{id}")
    public Result<UserAdminVO> update(@PathVariable("id") Long id,
                                      @Valid @RequestBody UserUpdateRequest request) {
        return Result.ok(userAdminService.update(id, request));
    }

    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@PathVariable("id") Long id,
                                      @Valid @RequestBody UserPasswordResetRequest request) {
        userAdminService.resetPassword(id, request);
        return Result.ok();
    }

    @PutMapping("/{id}/status")
    public Result<UserAdminVO> changeStatus(@PathVariable("id") Long id,
                                            @Valid @RequestBody UserStatusRequest request) {
        return Result.ok(userAdminService.changeStatus(id, request.status()));
    }
}
