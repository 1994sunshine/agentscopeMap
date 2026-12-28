// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

/**
 * 内置技能目录摘要响应 DTO（供前端展示快捷技能芯片）。
 */
public record SkillSummaryResponse(
        String name,
        String displayName,
        String description,
        String examplePrompt
) {
}
