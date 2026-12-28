// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import lombok.Data;

/**
 * 新建对话会话请求 DTO。
 */
@Data
public class CreateSessionRequest {
    /** 可选的会话初始标题（为空时默认使用“新对话”） */
    private String title;
}
