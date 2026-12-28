// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.event;

import lombok.Getter;

/**
 * 前后端约定的 SSE 下行事件名称枚举（对应 SSE 协议中的 {@code event:} 字段）。
 */
@Getter
public enum SseEventType {
    THINKING("thinking"),
    TEXT_DELTA("text_delta"),
    TOOL_START("tool_start"),
    TOOL_RESULT("tool_result"),
    MAP_ACTION("map_action"),
    DONE("done"),
    ERROR("error");

    private final String eventName;

    SseEventType(String eventName) {
        this.eventName = eventName;
    }
}
