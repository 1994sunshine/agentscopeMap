// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.config.MemoryProperties;
import com.agentscopemap.domain.dto.MemoryRequest;
import com.agentscopemap.domain.dto.MemoryResponse;
import com.agentscopemap.domain.entity.UserMemory;
import com.agentscopemap.domain.enums.MemoryCategory;
import com.agentscopemap.mapper.UserMemoryMapper;
import com.agentscopemap.metrics.AgentMapMetrics;
import com.agentscopemap.service.memory.MemoryRetrievalStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 多用户长期记忆管理与召回服务（按 {@code user_id} 严格隔离）。
 * <ul>
 *     <li>支持同用户同分类同标题自动覆盖去重；</li>
 *     <li>单用户记忆超出 {@code maxPerUser} 上限时按低重要度与最久未访问自动淘汰；</li>
 *     <li>提供给 AgentScope {@code MapMemoryTools}（受控读写）、{@code MapAgentPromptProvider}（自动召回注入）与前端“我的记忆”接口共用。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserMemoryService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final int DEFAULT_IMPORTANCE = 3;
    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MAX_CONTENT_LENGTH = 1000;

    private final UserMemoryMapper memoryMapper;
    private final MemoryRetrievalStrategy retrievalStrategy;
    private final MemoryProperties memoryProperties;
    private final AgentMapMetrics metrics;
    private final ObjectMapper objectMapper;
    @Qualifier("agentVirtualExecutor")
    private final AsyncTaskExecutor agentVirtualExecutor;

    /** 查询当前用户的长期记忆列表（支持按分类与关键词过滤） */
    public List<MemoryResponse> listMemories(Long userId, String category, String keyword) {
        LambdaQueryWrapper<UserMemory> wrapper = new LambdaQueryWrapper<UserMemory>()
                .eq(UserMemory::getUserId, userId)
                .orderByDesc(UserMemory::getImportance)
                .orderByDesc(UserMemory::getUpdatedAt);

        if (category != null && !category.isBlank()) {
            wrapper.eq(UserMemory::getCategory, MemoryCategory.parseOrDefault(category).name());
        }

        List<UserMemory> list = memoryMapper.selectList(wrapper);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim().toLowerCase(Locale.ROOT);
            list = list.stream()
                    .filter(m -> containsIgnoreCase(m.getTitle(), kw)
                            || containsIgnoreCase(m.getContent(), kw)
                            || containsIgnoreCase(m.getTags(), kw))
                    .toList();
        }
        return list.stream().map(this::toResponse).toList();
    }

    /** 新增或覆盖合并一条用户长期记忆（同 userId + category + title 自动更新） */
    @Transactional(rollbackFor = Exception.class)
    public MemoryResponse createOrUpsertMemory(Long userId, MemoryRequest request) {
        String category = MemoryCategory.parseOrDefault(request.getCategory()).name();
        String title = truncate(request.getTitle().trim(), MAX_TITLE_LENGTH);
        String content = truncate(request.getContent().trim(), MAX_CONTENT_LENGTH);
        String tags = request.getTags() != null && !request.getTags().isBlank() ? request.getTags().trim() : null;
        int importance = normalizeImportance(request.getImportance());
        String metadataJson = toJsonOrNull(request.getMetadata());
        OffsetDateTime now = OffsetDateTime.now();

        UserMemory existing = memoryMapper.selectOne(
                new LambdaQueryWrapper<UserMemory>()
                        .eq(UserMemory::getUserId, userId)
                        .eq(UserMemory::getCategory, category)
                        .eq(UserMemory::getTitle, title)
        );

        if (existing != null) {
            existing.setContent(content);
            if (tags != null) {
                existing.setTags(tags);
            }
            if (metadataJson != null) {
                existing.setMetadata(metadataJson);
            }
            existing.setImportance(importance);
            existing.setUpdatedAt(now);
            memoryMapper.updateById(existing);
            metrics.recordMemoryOp("upsert");
            return toResponse(existing);
        }

        enforcePerUserLimit(userId);

        UserMemory created = UserMemory.builder()
                .userId(userId)
                .category(category)
                .title(title)
                .content(content)
                .tags(tags)
                .metadata(metadataJson)
                .importance(importance)
                .accessCount(0)
                .createdAt(now)
                .updatedAt(now)
                .build();
        memoryMapper.insert(created);
        metrics.recordMemoryOp("upsert");
        return toResponse(created);
    }

    /** 更新指定记忆（严格校验所有权，越权抛 HTTP 403） */
    @Transactional(rollbackFor = Exception.class)
    public MemoryResponse updateMemory(Long userId, Long memoryId, MemoryRequest request) {
        UserMemory existing = requireOwnedMemory(userId, memoryId);
        existing.setCategory(MemoryCategory.parseOrDefault(request.getCategory()).name());
        existing.setTitle(truncate(request.getTitle().trim(), MAX_TITLE_LENGTH));
        existing.setContent(truncate(request.getContent().trim(), MAX_CONTENT_LENGTH));
        existing.setTags(request.getTags() != null && !request.getTags().isBlank() ? request.getTags().trim() : null);
        existing.setMetadata(toJsonOrNull(request.getMetadata()));
        existing.setImportance(normalizeImportance(request.getImportance()));
        existing.setUpdatedAt(OffsetDateTime.now());
        memoryMapper.updateById(existing);
        return toResponse(existing);
    }

    /** 删除单条记忆（严格校验所有权） */
    @Transactional(rollbackFor = Exception.class)
    public void deleteMemory(Long userId, Long memoryId) {
        requireOwnedMemory(userId, memoryId);
        memoryMapper.deleteById(memoryId);
        metrics.recordMemoryOp("delete");
    }

    /** 一键清空当前用户全部长期记忆 */
    @Transactional(rollbackFor = Exception.class)
    public void clearMemories(Long userId) {
        memoryMapper.delete(new LambdaQueryWrapper<UserMemory>().eq(UserMemory::getUserId, userId));
        metrics.recordMemoryOp("clear");
    }

    /**
     * 召回当前用户与查询最相关的 Top-K 长期记忆，并格式化为可注入系统提示词的精简文本。
     * 同时更新命中记忆的访问计数与时间。
     */
    public String retrieveFormattedMemories(Long userId, String queryText) {
        if (!memoryProperties.isEnabled() || userId == null) {
            return "";
        }
        int topK = Math.max(1, memoryProperties.getTopK());
        List<UserMemory> matched = retrievalStrategy.retrieveTopK(userId, queryText, topK);
        if (matched.isEmpty()) {
            metrics.recordMemoryOp("retrieve_miss");
            return "";
        }
        metrics.recordMemoryOp("retrieve_hit");

        int maxChars = Math.max(200, memoryProperties.getMaxInjectChars());
        StringBuilder sb = new StringBuilder();
        List<Long> hitIds = new ArrayList<>(matched.size());
        OffsetDateTime now = OffsetDateTime.now();

        for (UserMemory memory : matched) {
            String line = formatMemoryLine(memory);
            if (sb.length() + line.length() > maxChars) {
                break;
            }
            sb.append(line).append("\n");
            if (memory.getId() != null) {
                hitIds.add(memory.getId());
            }
        }
        if (!hitIds.isEmpty()) {
            touchAccessBatchAsync(hitIds, now);
        }
        return sb.toString().trim();
    }

    /** 校验指定记忆存在且归属当前用户（不存在抛 404，越权抛 403） */
    private UserMemory requireOwnedMemory(Long userId, Long memoryId) {
        UserMemory memory = memoryMapper.selectById(memoryId);
        if (memory == null) {
            throw new BusinessException(ErrorCode.MEMORY_NOT_FOUND, "记忆不存在: " + memoryId);
        }
        if (memory.getUserId() == null || !memory.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, "无权访问其他用户的长期记忆");
        }
        return memory;
    }

    /** 控制单用户记忆总数不超过上限，超限时优先淘汰低重要度且最久未访问的历史记录 */
    private void enforcePerUserLimit(Long userId) {
        int limit = Math.max(10, memoryProperties.getMaxPerUser());
        List<UserMemory> existing = memoryMapper.selectList(
                new LambdaQueryWrapper<UserMemory>().eq(UserMemory::getUserId, userId)
        );
        if (existing.size() < limit) {
            return;
        }
        existing.sort(Comparator
                .comparingInt((UserMemory m) -> m.getImportance() != null ? m.getImportance() : DEFAULT_IMPORTANCE)
                .thenComparing(m -> m.getLastAccessedAt() != null ? m.getLastAccessedAt() : m.getUpdatedAt()));
        int toRemove = existing.size() - limit + 1;
        for (int i = 0; i < toRemove && i < existing.size(); i++) {
            memoryMapper.deleteById(existing.get(i).getId());
        }
    }

    /** 在虚拟线程中以单条批量 SQL 异步累加命中记忆的访问次数，避免阻塞首字响应 */
    private void touchAccessBatchAsync(List<Long> memoryIds, OffsetDateTime now) {
        Runnable task = () -> {
            try {
                memoryMapper.update(null, new LambdaUpdateWrapper<UserMemory>()
                        .in(UserMemory::getId, memoryIds)
                        .setSql("access_count = COALESCE(access_count, 0) + 1")
                        .set(UserMemory::getLastAccessedAt, now));
            } catch (Exception ex) {
                log.debug("Ignoring memory batch access counter update error for ids {}: {}", memoryIds, ex.getMessage());
            }
        };
        if (agentVirtualExecutor != null) {
            agentVirtualExecutor.execute(task);
        } else {
            task.run();
        }
    }

    /** 将单条记忆格式化为适合注入 System Prompt 的单行 Markdown 文本 */
    private String formatMemoryLine(UserMemory memory) {
        StringBuilder sb = new StringBuilder();
        sb.append("- [").append(memory.getCategory()).append("] ")
                .append(memory.getTitle()).append("：")
                .append(memory.getContent());
        if (memory.getTags() != null && !memory.getTags().isBlank()) {
            sb.append(" (标签: ").append(memory.getTags()).append(")");
        }
        return sb.toString();
    }

    /** 将重要度归一化约束在 1~5 闭区间内（未传时默认 3） */
    private int normalizeImportance(Integer importance) {
        if (importance == null) {
            return DEFAULT_IMPORTANCE;
        }
        return Math.max(1, Math.min(5, importance));
    }

    /** 忽略大小写判断源字符串是否包含指定小写关键字 */
    private boolean containsIgnoreCase(String source, String lowerKeyword) {
        return source != null && source.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    /** 将扩展元数据 Map 序列化为 JSON 字符串 */
    private String toJsonOrNull(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (Exception ex) {
            log.warn("Failed to serialize memory metadata: {}", ex.getMessage());
            return null;
        }
    }

    /** 将 JSON 字符串反序列化为扩展元数据 Map，解析失败时返回 {@code null} */
    private Map<String, Object> fromJsonOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (Exception ex) {
            log.debug("Failed to deserialize memory metadata: {}", ex.getMessage());
            return null;
        }
    }

    /** 将长期记忆实体转换为对外响应 DTO */
    private MemoryResponse toResponse(UserMemory m) {
        return new MemoryResponse(
                m.getId(),
                m.getCategory(),
                m.getTitle(),
                m.getContent(),
                m.getTags(),
                fromJsonOrNull(m.getMetadata()),
                m.getImportance(),
                m.getAccessCount(),
                m.getLastAccessedAt(),
                m.getCreatedAt(),
                m.getUpdatedAt()
        );
    }

    /** 按最大字符数截断字符串 */
    private String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen);
    }
}
