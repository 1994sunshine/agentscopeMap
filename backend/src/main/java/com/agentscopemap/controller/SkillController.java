// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.agentscopemap.domain.dto.SkillSummaryResponse;
import com.agentscopemap.service.SkillCatalogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 地图智能体技能目录查询控制器。
 */
@Tag(name = "Skills", description = "AgentScope 内置地图技能目录接口")
@RestController
@RequestMapping("/api/v1/skills")
@RequiredArgsConstructor
public class SkillController {

    private final SkillCatalogService skillCatalogService;

    /** 返回当前已加载的全部内置地图技能元数据，供前端渲染快捷选择芯片 */
    @Operation(summary = "查询当前可用的内置地图技能列表")
    @GetMapping
    public List<SkillSummaryResponse> listSkills() {
        return skillCatalogService.listSkills();
    }
}
