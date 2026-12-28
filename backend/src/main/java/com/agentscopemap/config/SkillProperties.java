// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AgentScope 技能系统配置项。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.skills")
public class SkillProperties {

    /** 是否启用 AgentScope 动态技能系统 */
    private boolean enabled = true;

    /** classpath 下存放 SKILL.md 的根目录（默认 resources/skills） */
    private String classpathDir = "skills";
}
