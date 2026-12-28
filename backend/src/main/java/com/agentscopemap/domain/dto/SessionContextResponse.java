// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import java.time.OffsetDateTime;

/**
 * 会话上下文状态与压缩指标响应 DTO。
 */
public record SessionContextResponse(
        String sessionId,
        int turnCount,
        int maxTurns,
        int estimatedTokens,
        int tokenBudget,
        double usageRatio,
        int compactedCount,
        OffsetDateTime lastCompactedAt,
        String contextSummary,
        boolean turnLimitReached
) {
}
