// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.event;

import java.util.Map;

/**
 * SSE {@code map_action} 事件载荷结构，包含指令类型（{@link MapActionType} 名称）与具体参数字典。
 */
public record MapActionPayload(
        String action,
        Map<String, Object> payload
) {
    /** 构造携带强类型动作名与载荷映射的 {@link MapActionPayload}（空载荷自动回退为空 Map） */
    public static MapActionPayload of(MapActionType type, Map<String, Object> payload) {
        return new MapActionPayload(type.name(), payload);
    }
}
