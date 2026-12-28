// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.domain.dto.AuthResponse;
import com.agentscopemap.domain.dto.LoginRequest;
import com.agentscopemap.domain.dto.RegisterRequest;
import com.agentscopemap.domain.dto.UserProfileResponse;
import com.agentscopemap.domain.entity.AppUser;
import com.agentscopemap.domain.enums.UserStatus;
import com.agentscopemap.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.Locale;

/**
 * 用户注册、登录、资料查询与登出核心认证服务（基于 Sa-Token JWT + Redis 持久层 + BCrypt）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AppUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    /** JWT 默认有效期（秒，与 sa-token.timeout 保持一致） */
    @Value("${sa-token.timeout:604800}")
    private long tokenTimeoutSeconds;

    /**
     * 注册新账号并自动签发 JWT 令牌。
     * 用户名统一做 trim 并转小写存储，确保大小写不敏感唯一；并发唯一键冲突兜底转换为 409。
     */
    public AuthResponse register(RegisterRequest request) {
        String username = normalizeUsername(request.getUsername());
        AppUser existing = userMapper.selectOne(
                new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, username)
        );
        if (existing != null) {
            throw new BusinessException(ErrorCode.USER_ALREADY_EXISTS, "用户名「" + username + "」已被注册");
        }

        String nickname = (request.getNickname() != null && !request.getNickname().isBlank())
                ? request.getNickname().trim()
                : request.getUsername().trim();
        String email = (request.getEmail() != null && !request.getEmail().isBlank())
                ? request.getEmail().trim()
                : null;
        OffsetDateTime now = OffsetDateTime.now();

        AppUser user = AppUser.builder()
                .username(username)
                .nickname(nickname)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .email(email)
                .status(UserStatus.ACTIVE.name())
                .createdAt(now)
                .updatedAt(now)
                .build();
        try {
            userMapper.insert(user);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.USER_ALREADY_EXISTS, "用户名「" + username + "」已被注册");
        }

        log.info("Registered new user id={}, username={}", user.getId(), user.getUsername());
        return issueTokenResponse(user);
    }

    /**
     * 校验用户名密码并签发 JWT 令牌（登录状态持久化至 Sa-Token Redis/内存存储）。
     */
    public AuthResponse login(LoginRequest request) {
        String username = normalizeUsername(request.getUsername());
        AppUser user = userMapper.selectOne(
                new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, username)
        );
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS, "用户名或密码错误");
        }
        if (!UserStatus.ACTIVE.name().equalsIgnoreCase(user.getStatus())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, "该账号已被禁用，请联系管理员");
        }
        return issueTokenResponse(user);
    }

    /**
     * 查询当前登录用户的公开资料。
     */
    public UserProfileResponse getProfile(Long userId) {
        AppUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在或登录态已失效");
        }
        return toProfile(user);
    }

    /**
     * 退出当前登录会话（服务端持久层立即吊销当前令牌）。
     */
    public void logout() {
        StpUtil.logout();
    }

    /** 归一化用户名（去除首尾空白并转小写），确保账号大小写不敏感唯一 */
    private String normalizeUsername(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** 执行 Sa-Token 登录登记并构造携带 Bearer JWT 与过期时间的认证响应 */
    private AuthResponse issueTokenResponse(AppUser user) {
        StpUtil.login(user.getId());
        String token = StpUtil.getTokenValue();
        long expiresIn = StpUtil.getTokenTimeout();
        if (expiresIn <= 0) {
            expiresIn = tokenTimeoutSeconds;
        }
        return new AuthResponse(token, "Bearer", expiresIn, toProfile(user));
    }

    /** 将用户实体转换为不含密码哈希的公开资料 DTO */
    private UserProfileResponse toProfile(AppUser user) {
        return new UserProfileResponse(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getEmail(),
                user.getCreatedAt()
        );
    }
}
