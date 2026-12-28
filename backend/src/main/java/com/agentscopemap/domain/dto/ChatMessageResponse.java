// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import com.agentscopemap.domain.event.MapActionPayload;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 历史对话单条消息响应 DTO（包含深度思考过程、工具调用记录、地图动作快照与 Token 消耗统计）。
 */
public record ChatMessageResponse(
        Long id,
        String sessionId,
        String role,
        String content,
        String reasoningContent,
        List<Map<String, Object>> toolCalls,
        List<MapActionPayload> mapActions,
        Map<String, Object> tokenUsage,
        OffsetDateTime createdAt
) {
}
