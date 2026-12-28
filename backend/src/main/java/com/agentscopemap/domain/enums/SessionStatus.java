// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.enums;

/**
 * 对话会话运行状态枚举，消除代码中的状态魔法字符串。
 */
public enum SessionStatus {
    /** 空闲状态：当前无运行中的智能体推理任务 */
    IDLE,
    /** 运行中状态：当前存在活跃的 SSE 流式推理任务 */
    RUNNING
}
