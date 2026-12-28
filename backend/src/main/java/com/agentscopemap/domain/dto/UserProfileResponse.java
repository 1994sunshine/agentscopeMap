// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import java.time.OffsetDateTime;

/**
 * 当前登录用户基础信息响应体（不含密码哈希）。
 */
public record UserProfileResponse(
        Long id,
        String username,
        String nickname,
        String email,
        OffsetDateTime createdAt
) {
}
