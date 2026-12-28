// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.agentscopemap.domain.dto.AuthResponse;
import com.agentscopemap.domain.dto.LoginRequest;
import com.agentscopemap.domain.dto.LogoutResponse;
import com.agentscopemap.domain.dto.RegisterRequest;
import com.agentscopemap.domain.dto.UserProfileResponse;
import com.agentscopemap.security.AuthContext;
import com.agentscopemap.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号认证接口控制器：提供注册、登录、获取当前用户信息与退出登录接口。
 */
@Tag(name = "Authentication", description = "多用户账号注册、JWT 登录与个人资料接口")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /** 注册新用户账号（用户名自动转小写去重）并签发 Bearer JWT */
    @Operation(summary = "注册新用户并返回 JWT 令牌")
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    /** 校验账号密码并签发 JWT 登录令牌 */
    @Operation(summary = "用户名密码登录并返回 JWT 令牌")
    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    /** 查询当前已登录用户的公开资料 */
    @Operation(summary = "获取当前已登录用户信息（需携带 Bearer Token）")
    @GetMapping("/me")
    public UserProfileResponse me() {
        return authService.getProfile(AuthContext.currentUserId());
    }

    /** 退出当前登录态并在服务端持久层即时吊销令牌 */
    @Operation(summary = "退出当前登录态")
    @PostMapping("/logout")
    public LogoutResponse logout() {
        authService.logout();
        return new LogoutResponse(true);
    }
}
