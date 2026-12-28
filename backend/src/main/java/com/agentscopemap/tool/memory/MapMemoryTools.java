// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool.memory;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.config.MemoryProperties;
import com.agentscopemap.domain.dto.MemoryRequest;
import com.agentscopemap.domain.dto.MemoryResponse;
import com.agentscopemap.service.UserMemoryService;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 面向 AgentScope 2.1 原生 {@code @Tool} 机制的多用户长期记忆工具集（零过时 API 依赖）。
 * 通过 {@link MapTurnContext#getUserId()} 自动绑定当前登录用户，确保跨用户严格隔离：
 * <ul>
 *     <li>{@code record_to_memory}：受控写入用户长期有效的常用地点、出行偏好或收藏事实（同标题自动去重覆盖）；</li>
 *     <li>{@code retrieve_from_memory}：在多步推理中按需二次检索当前用户的跨会话长期记忆。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class MapMemoryTools {

    private final UserMemoryService userMemoryService;
    private final MemoryProperties memoryProperties;

    /** 受控写入长期记忆工具：仅保存当前用户长期可复用的地点、偏好或事实，同分类同标题自动覆盖去重 */
    @Tool(name = "record_to_memory", description = "记录用户长期有效的常用地点（家/公司/常驻城市）、出行偏好或明确要求记住的事实；禁止记录普通闲聊或一次性临时搜索")
    public Map<String, Object> recordToMemory(
            @ToolParam(name = "category", description = "记忆分类：LOCATION（常用地点）、PREFERENCE（出行与检索偏好）、FACT（收藏或重要事实）") String category,
            @ToolParam(name = "title", description = "简短标题，如：家、公司、常驻城市、通勤偏好") String title,
            @ToolParam(name = "content", description = "精炼、可复用的记忆内容（地点类尽量包含城市、地址或 WGS84 经纬度）") String content,
            @ToolParam(name = "tags", description = "逗号分隔的检索标签（可选），如：家,回家,浦东新区", required = false) String tags,
            @ToolParam(name = "importance", description = "重要度 1~5（可选，默认 4）", required = false) Integer importance,
            MapTurnContext turnContext
    ) {
        if (!memoryProperties.isEnabled()) {
            return Map.of("saved", false, "message", "长期记忆功能当前未开启");
        }
        Long userId = turnContext != null ? turnContext.getUserId() : null;
        if (userId == null) {
            return Map.of("saved", false, "message", "缺少当前用户上下文，无法写入长期记忆");
        }
        if (title == null || title.isBlank() || content == null || content.isBlank()) {
            return Map.of("saved", false, "message", "title 和 content 不能为空");
        }

        MemoryRequest req = new MemoryRequest();
        req.setCategory(category);
        req.setTitle(title);
        req.setContent(content);
        req.setTags(tags);
        req.setImportance(importance != null ? importance : 4);

        MemoryResponse saved = userMemoryService.createOrUpsertMemory(userId, req);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("saved", true);
        res.put("id", saved.id());
        res.put("category", saved.category());
        res.put("title", saved.title());
        res.put("content", saved.content());
        return res;
    }

    /** 二次检索长期记忆工具：在多步推理中按当前登录用户身份检索相关的跨会话长期记忆 */
    @Tool(name = "retrieve_from_memory", description = "按关键词检索当前登录用户的跨会话长期记忆（如常用地点、出行习惯与历史偏好）", readOnly = true)
    public Map<String, Object> retrieveFromMemory(
            @ToolParam(name = "query", description = "检索关键词或短语，如：回家、公司地址、骑行偏好") String query,
            MapTurnContext turnContext
    ) {
        if (!memoryProperties.isEnabled()) {
            return Map.of("found", false, "memories", "");
        }
        Long userId = turnContext != null ? turnContext.getUserId() : null;
        if (userId == null) {
            return Map.of("found", false, "memories", "");
        }
        String formatted = userMemoryService.retrieveFormattedMemories(userId, query);
        return Map.of(
                "found", !formatted.isBlank(),
                "memories", formatted
        );
    }
}
