// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 发起 SSE 流式对话请求 DTO（{@code POST /api/v1/chat/stream}）。
 */
@Data
public class ChatStreamRequest {

    /** 目标会话 ID（为空时由后端自动新建会话） */
    private String sessionId;

    /** 用户本轮输入的自然语言提问 */
    @NotBlank(message = "message 不能为空")
    @Size(max = 8000, message = "message 长度不能超过 8000 字符")
    private String message;

    /** 前端实时采集的地图视口、图层及覆盖物摘要快照 */
    private MapContextDto mapContext;

    /** 可选：前端显式指定的内置技能名（如 trip-planner / commute-comparator / around-scout） */
    @Size(max = 64, message = "skillName 长度不能超过 64 字符")
    private String skillName;
}
