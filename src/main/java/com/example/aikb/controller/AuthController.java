package com.example.aikb.controller;

import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.Result;
import com.example.aikb.model.dto.LoginRequest;
import com.example.aikb.model.dto.LoginResponse;
import com.example.aikb.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public Result<LoginResponse> login(@RequestBody @Valid LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    @GetMapping("/me")
    public Result<AuthUser> me() {
        return Result.ok(authService.currentUser());
    }
}
