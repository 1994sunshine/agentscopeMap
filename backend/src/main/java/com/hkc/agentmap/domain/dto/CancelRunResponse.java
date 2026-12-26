// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.hkc.agentmap.domain.dto;

/**
 * 中止运行中流式任务响应 DTO。
 */
public record CancelRunResponse(String sessionId, boolean cancelled) {
}
