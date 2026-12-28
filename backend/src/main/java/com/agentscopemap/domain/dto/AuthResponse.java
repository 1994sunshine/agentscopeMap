// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

/**
 * 登录 / 注册成功后的统一认证响应体（含无状态 JWT 令牌及用户资料）。
 */
public record AuthResponse(
        String token,
        String tokenType,
        long expiresIn,
        UserProfileResponse user
) {
}
