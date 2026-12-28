// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import java.util.List;

/**
 * 返回给大模型的精简路径摘要（严格剥离原始折线坐标 polyline，完整轨迹由 SSE map_action 双通道下发前端）。
 */
public record RouteSummaryDto(
        String mode,
        String origin,
        String destination,
        long distanceMeters,
        long durationSeconds,
        String strategy,
        String tolls,
        Integer trafficLights,
        List<String> keySteps,
        String mapRenderHint
) {
}
