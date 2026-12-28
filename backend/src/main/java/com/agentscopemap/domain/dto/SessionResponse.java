// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import java.time.OffsetDateTime;

/**
 * 会话列表项响应 DTO（含当前轮次与压缩次数摘要）。
 */
public record SessionResponse(
        String id,
        String title,
        String status,
        Integer turnCount,
        Integer compactedCount,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
