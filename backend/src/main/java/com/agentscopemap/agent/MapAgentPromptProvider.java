// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.domain.dto.MapContextDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * 地图智能体系统提示词提供与格式化器。
 * <ul>
 *     <li>启动时一次性加载静态模板 {@code prompts/map-agent-system.md}，供单例 {@code ReActAgent} 作为不变前缀以提升大模型 Prefix Cache 命中率；</li>
 *     <li>配合 AgentScope 2.1 原生 {@code MapDynamicPromptMiddleware}，在每轮 {@code onSystemPrompt} 阶段将实时地图视角、
 *         覆盖物快照、长期记忆、历史摘要与指定技能格式化后追加至提示词末尾。</li>
 * </ul>
 */
@Slf4j
@Component
public class MapAgentPromptProvider {

    /** 静态基础系统提示词内容 */
    private final String baseSystemPrompt;

    public MapAgentPromptProvider() {
        this.baseSystemPrompt = loadBasePrompt();
    }

    /** 返回从 {@code prompts/map-agent-system.md} 加载的静态基础系统提示词 */
    public String getBaseSystemPrompt() {
        return baseSystemPrompt;
    }

    /**
     * 将本轮动态上下文（指定技能、长期记忆、历史摘要、实时地图快照与覆盖物）追加到基础系统提示词末尾。
     */
    public String appendDynamicContext(String sysPrompt, MapTurnContext turnContext) {
        String base = sysPrompt != null ? sysPrompt : baseSystemPrompt;
        String suffix = formatDynamicContext(turnContext);
        return suffix.isEmpty() ? base : base + suffix;
    }

    /**
     * 将 {@link MapTurnContext} 中的动态上下文格式化为结构化 Markdown 片段（无动态内容时返回空字符串）。
     */
    public String formatDynamicContext(MapTurnContext turnContext) {
        if (turnContext == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();

        if (turnContext.getActiveSkillName() != null && !turnContext.getActiveSkillName().isBlank()) {
            sb.append("\n\n## 本轮指定技能\n");
            sb.append("用户已显式指定使用技能 `").append(turnContext.getActiveSkillName().trim())
                    .append("`。请优先加载并严格遵循该技能的工作流规范完成本轮任务。\n");
        }

        if (turnContext.getLongTermMemories() != null && !turnContext.getLongTermMemories().isBlank()) {
            sb.append("\n\n## 当前用户跨会话长期记忆（已自动检索）\n");
            sb.append(turnContext.getLongTermMemories().trim()).append("\n");
        }

        if (turnContext.getContextSummary() != null && !turnContext.getContextSummary().isBlank()) {
            sb.append("\n\n## 本会话早期历史摘要\n");
            sb.append(turnContext.getContextSummary().trim()).append("\n");
        }

        appendMapSnapshot(sb, turnContext.getMapContext());
        return sb.toString();
    }

    /** 将前端实时上报的地图视口（中心点/缩放/俯仰/方位/可操作图层）与已渲染覆盖物摘要格式化追加 */
    private void appendMapSnapshot(StringBuilder sb, MapContextDto mapContext) {
        if (mapContext == null) {
            return;
        }
        sb.append("\n\n## 当前前端地图实时快照\n");
        if (mapContext.getCenter() != null) {
            sb.append("- 中心点 (WGS84): lng=").append(mapContext.getCenter().getLng())
                    .append(", lat=").append(mapContext.getCenter().getLat()).append("\n");
        }
        if (mapContext.getZoom() != null) {
            sb.append("- 缩放级别 zoom: ").append(mapContext.getZoom()).append("\n");
        }
        if (mapContext.getPitch() != null) {
            sb.append("- 俯仰角 pitch: ").append(mapContext.getPitch()).append("\n");
        }
        if (mapContext.getBearing() != null) {
            sb.append("- 方位角 bearing: ").append(mapContext.getBearing()).append("\n");
        }
        if (mapContext.getLayers() != null && !mapContext.getLayers().isEmpty()) {
            String layerNames = mapContext.getLayers().stream()
                    .limit(20)
                    .map(l -> l.getId() + "(" + (l.getType() != null ? l.getType() : "layer") + ")")
                    .collect(Collectors.joining(", "));
            sb.append("- 当前可操作图层: ").append(layerNames).append("\n");
        }
        appendOverlaySummary(sb, mapContext.getOverlays());
    }

    /** 将当前地图画布已渲染的精简覆盖物（POI 点位/路线/区域）格式化追加到系统提示词 */
    private void appendOverlaySummary(StringBuilder sb, MapContextDto.OverlaySummaryDto overlays) {
        if (overlays == null) {
            return;
        }
        if (overlays.getMarkers() != null && !overlays.getMarkers().isEmpty()) {
            sb.append("- 当前地图已标注点位:\n");
            overlays.getMarkers().stream().limit(15).forEach(m -> {
                sb.append("  ");
                if (m.getIndex() != null) {
                    sb.append("#").append(m.getIndex()).append(" ");
                }
                sb.append(m.getName() != null ? m.getName() : "未命名点位");
                if (m.getLng() != null && m.getLat() != null) {
                    sb.append(" (").append(m.getLng()).append(",").append(m.getLat()).append(")");
                }
                if (m.getAddress() != null && !m.getAddress().isBlank()) {
                    sb.append(" - ").append(m.getAddress());
                }
                sb.append("\n");
            });
        }
        if (overlays.getRoutes() != null && !overlays.getRoutes().isEmpty()) {
            sb.append("- 当前地图已绘制路线:\n");
            overlays.getRoutes().stream().limit(3).forEach(r -> {
                sb.append("  [").append(r.getMode() != null ? r.getMode() : "route").append("] ");
                if (r.getOrigin() != null || r.getDestination() != null) {
                    sb.append(r.getOrigin() != null ? r.getOrigin() : "起点")
                            .append(" -> ")
                            .append(r.getDestination() != null ? r.getDestination() : "终点");
                }
                if (r.getSummary() != null && !r.getSummary().isBlank()) {
                    sb.append("：").append(r.getSummary());
                }
                sb.append("\n");
            });
        }
        if (overlays.getPolygons() != null && !overlays.getPolygons().isEmpty()) {
            String names = overlays.getPolygons().stream()
                    .limit(3)
                    .map(p -> p.getName() != null ? p.getName() : "区域")
                    .collect(Collectors.joining(", "));
            sb.append("- 当前地图已高亮区域: ").append(names).append("\n");
        }
    }

    /** 从 classpath 加载基础系统提示词模板，读取失败时回退至内置默认提示词 */
    private String loadBasePrompt() {
        try {
            ClassPathResource resource = new ClassPathResource("prompts/map-agent-system.md");
            return new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            log.warn("Could not load prompts/map-agent-system.md, using fallback prompt");
            return "你是 AgentScopeMap 智能地图助手，擅长使用高德地图与 GIS 工具解答地理查询、路线规划与地图视图操控问题。";
        }
    }
}
