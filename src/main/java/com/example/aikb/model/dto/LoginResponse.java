package com.example.aikb.model.dto;

import com.example.aikb.auth.AuthUser;

public record LoginResponse(String token, long expiresIn, AuthUser user) {
}
