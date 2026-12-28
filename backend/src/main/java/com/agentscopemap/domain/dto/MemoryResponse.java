// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 用户长期记忆响应 DTO。
 */
public record MemoryResponse(
        Long id,
        String category,
        String title,
        String content,
        String tags,
        Map<String, Object> metadata,
        Integer importance,
        Integer accessCount,
        OffsetDateTime lastAccessedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
