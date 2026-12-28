// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import com.agentscopemap.config.SkillProperties;
import com.agentscopemap.domain.dto.SkillSummaryResponse;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.ClasspathSkillRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * AgentScope 技能目录加载与查询服务。
 * <p>
 * 一期基于 {@link ClasspathSkillRepository} 加载仓库内置的 {@code resources/skills/*&#47;SKILL.md}，
 * 并通过 {@code List<AgentSkillRepository>} 架构预留二期叠加 {@code JdbcAgentSkillRepository} 在线管理扩展位。
 */
@Slf4j
@Service
public class SkillCatalogService {

    private final SkillProperties skillProperties;
    private final List<AgentSkillRepository> repositories;

    public SkillCatalogService(SkillProperties skillProperties) {
        this.skillProperties = skillProperties;
        this.repositories = initRepositories(skillProperties);
    }

    /** 启动时按配置初始化技能仓库列表（默认加载 classpath 下的内置 {@code SKILL.md}） */
    private List<AgentSkillRepository> initRepositories(SkillProperties properties) {
        if (!properties.isEnabled()) {
            log.info("AgentScope skill system is disabled by configuration");
            return List.of();
        }
        List<AgentSkillRepository> list = new ArrayList<>();
        try {
            ClasspathSkillRepository classpathRepo = new ClasspathSkillRepository(properties.getClasspathDir());
            list.add(classpathRepo);
            log.info("Loaded {} built-in AgentScope skills from classpath '{}': {}",
                    classpathRepo.getAllSkillNames().size(),
                    properties.getClasspathDir(),
                    classpathRepo.getAllSkillNames());
        } catch (IOException ex) {
            log.warn("Failed to initialize ClasspathSkillRepository from '{}': {}",
                    properties.getClasspathDir(), ex.getMessage());
        }
        // TODO(SkillAdmin): 二期如需支持后台页面动态维护技能，在此追加 JdbcAgentSkillRepository
        return Collections.unmodifiableList(list);
    }

    /** 返回供 ReActAgent.Builder 挂载的只读技能仓库列表 */
    public List<AgentSkillRepository> getSkillRepositories() {
        return repositories;
    }

    /** 判断技能系统是否已启用且存在可用技能仓库 */
    public boolean isEnabled() {
        return skillProperties.isEnabled() && !repositories.isEmpty();
    }

    /** 查询全部可用技能摘要（供前端展示技能选择芯片） */
    public List<SkillSummaryResponse> listSkills() {
        if (!isEnabled()) {
            return List.of();
        }
        List<SkillSummaryResponse> results = new ArrayList<>();
        for (AgentSkillRepository repo : repositories) {
            for (AgentSkill skill : repo.getAllSkills()) {
                String displayName = metadataString(skill, "displayName", skill.getName());
                String examplePrompt = metadataString(skill, "examplePrompt", "");
                results.add(new SkillSummaryResponse(
                        skill.getName(),
                        displayName,
                        skill.getDescription(),
                        examplePrompt
                ));
            }
        }
        results.sort(Comparator.comparing(SkillSummaryResponse::name));
        return results;
    }

    /** 校验指定技能名称是否存在 */
    public boolean hasSkill(String skillName) {
        if (skillName == null || skillName.isBlank() || !isEnabled()) {
            return false;
        }
        String target = skillName.trim();
        for (AgentSkillRepository repo : repositories) {
            if (repo.skillExists(target)) {
                return true;
            }
        }
        return false;
    }

    /** 从技能 YAML Frontmatter 元数据中读取字符串字段，缺失或为空时返回默认值 */
    private String metadataString(AgentSkill skill, String key, String fallback) {
        Object val = skill.getMetadataValue(key);
        if (val != null) {
            String str = String.valueOf(val).trim();
            if (!str.isEmpty()) {
                return str;
            }
        }
        return fallback;
    }

    /** 容器销毁前依次关闭已挂载的技能仓库资源 */
    @PreDestroy
    public void closeRepositories() {
        for (AgentSkillRepository repo : repositories) {
            try {
                repo.close();
            } catch (Exception ex) {
                log.debug("Ignoring error closing skill repository: {}", ex.getMessage());
            }
        }
    }
}
