// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.agent.MapAgentFactory;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.domain.dto.ChatMessageResponse;
import com.agentscopemap.domain.dto.MapContextDto;
import com.agentscopemap.domain.dto.SessionResponse;
import com.agentscopemap.domain.entity.ChatMessage;
import com.agentscopemap.domain.entity.ChatSession;
import com.agentscopemap.domain.enums.SessionStatus;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.mapper.ChatMessageMapper;
import com.agentscopemap.mapper.ChatSessionMapper;
import io.agentscope.core.state.AgentStateStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 对话会话与历史消息持久化服务（严格按 {@code userId} 执行多用户数据隔离）。
 * 负责会话 CRUD、所有权校验、历史消息与 {@code mapActions} 地图快照读写，以及删除会话时联动清理 AgentScope 状态库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    private static final TypeReference<List<MapActionPayload>> MAP_ACTIONS_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<Map<String, Object>>> TOOL_CALLS_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> USAGE_TYPE = new TypeReference<>() {};

    private static final String DEFAULT_SESSION_TITLE = "新对话";
    /** 前端新建会话或默认占位标题集合：收到首条真实提问时自动替换为问题摘要 */
    private static final Set<String> PLACEHOLDER_TITLES = Set.of(DEFAULT_SESSION_TITLE, "新地图对话");
    private static final int MAX_LIST_LIMIT = 100;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final AgentStateStore agentStateStore;
    /** 延迟获取 MapAgentFactory，避免与 MapContextCompactionPreparer 形成循环依赖 */
    private final ObjectProvider<MapAgentFactory> agentFactoryProvider;
    private final ObjectMapper objectMapper;

    /** 为指定用户创建新的对话会话 */
    public SessionResponse createSession(Long userId, String title) {
        OffsetDateTime now = OffsetDateTime.now();
        ChatSession session = ChatSession.builder()
                .id(UUID.randomUUID().toString().replace("-", ""))
                .userId(userId)
                .title(title != null && !title.isBlank() ? truncate(title.trim(), 200) : DEFAULT_SESSION_TITLE)
                .status(SessionStatus.IDLE.name())
                .turnCount(0)
                .compactedCount(0)
                .createdAt(now)
                .updatedAt(now)
                .build();
        sessionMapper.insert(session);
        return toResponse(session);
    }

    /**
     * 获取当前用户拥有的已有会话；若未传 {@code sessionId} 或记录不存在则自动为当前用户新建会话。
     * 若指定 {@code sessionId} 归属其他用户，则立即抛出 HTTP 403 {@link ErrorCode#ACCESS_DENIED} 阻止越权访问。
     */
    public ChatSession getOrCreateSession(Long userId, String sessionId, String initialMessage) {
        if (sessionId != null && !sessionId.isBlank()) {
            ChatSession existing = sessionMapper.selectById(sessionId);
            if (existing != null) {
                verifyOwner(existing, userId);
                if (existing.getTitle() != null && PLACEHOLDER_TITLES.contains(existing.getTitle().trim())
                        && initialMessage != null && !initialMessage.isBlank()) {
                    existing.setTitle(truncate(initialMessage.trim(), 40));
                    existing.setUpdatedAt(OffsetDateTime.now());
                    sessionMapper.updateById(existing);
                }
                return existing;
            }
            // 若调用方预生成了 sessionId，则自动按该 ID 为当前用户补建会话记录
            OffsetDateTime now = OffsetDateTime.now();
            ChatSession created = ChatSession.builder()
                    .id(sessionId)
                    .userId(userId)
                    .title(initialMessage != null && !initialMessage.isBlank() ? truncate(initialMessage.trim(), 40) : DEFAULT_SESSION_TITLE)
                    .status(SessionStatus.IDLE.name())
                    .turnCount(0)
                    .compactedCount(0)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            sessionMapper.insert(created);
            return created;
        }
        SessionResponse resp = createSession(userId, initialMessage != null ? truncate(initialMessage.trim(), 40) : DEFAULT_SESSION_TITLE);
        return sessionMapper.selectById(resp.id());
    }

    /** 校验指定会话存在且归属当前用户（不存在抛 404，归属他人抛 403） */
    public ChatSession requireOwnedSession(Long userId, String sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND, "会话不存在: " + sessionId);
        }
        verifyOwner(session, userId);
        return session;
    }

    /** 分页查询当前登录用户的历史会话列表（使用 MyBatis-Plus 标准分页插件，严格过滤 {@code user_id}） */
    public List<SessionResponse> listSessions(Long userId, int limit, int offset) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_LIST_LIMIT));
        int safeOffset = Math.max(0, offset);
        LambdaQueryWrapper<ChatSession> wrapper = new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getUserId, userId)
                .orderByDesc(ChatSession::getUpdatedAt);

        List<ChatSession> sessions;
        if (safeOffset % safeLimit == 0) {
            long currentPage = (safeOffset / safeLimit) + 1L;
            Page<ChatSession> page = Page.of(currentPage, safeLimit, false);
            sessions = sessionMapper.selectPage(page, wrapper).getRecords();
        } else {
            Page<ChatSession> page = Page.of(1L, safeOffset + safeLimit, false);
            List<ChatSession> fetched = sessionMapper.selectPage(page, wrapper).getRecords();
            sessions = safeOffset >= fetched.size()
                    ? Collections.emptyList()
                    : fetched.subList(safeOffset, Math.min(fetched.size(), safeOffset + safeLimit));
        }
        return sessions.stream().map(this::toResponse).toList();
    }

    /** 查询指定会话的历史消息（先校验会话归属当前用户） */
    public List<ChatMessageResponse> getMessages(Long userId, String sessionId) {
        requireOwnedSession(userId, sessionId);
        List<ChatMessage> messages = messageMapper.selectList(
                new LambdaQueryWrapper<ChatMessage>()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .orderByAsc(ChatMessage::getId)
        );
        return messages.stream().map(this::toMessageResponse).toList();
    }

    /** 保存单条消息及其附带的工具调用记录、地图动作快照与 Token 消耗 */
    public ChatMessage saveMessage(
            String sessionId,
            String role,
            String content,
            String reasoningContent,
            List<Map<String, Object>> toolCalls,
            List<MapActionPayload> mapActions,
            Map<String, Object> tokenUsage
    ) {
        ChatMessage msg = ChatMessage.builder()
                .sessionId(sessionId)
                .role(role)
                .content(content)
                .reasoningContent(reasoningContent)
                .toolCalls(toJsonOrNull(toolCalls))
                .mapActions(toJsonOrNull(mapActions))
                .tokenUsage(toJsonOrNull(tokenUsage))
                .createdAt(OffsetDateTime.now())
                .build();
        messageMapper.insert(msg);
        touchSession(sessionId);
        return msg;
    }

    /** 更新会话当前运行状态（{@code IDLE} / {@code RUNNING}）并刷新更新时间 */
    public void updateSessionStatus(String sessionId, String status) {
        sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getId, sessionId)
                .set(ChatSession::getStatus, status)
                .set(ChatSession::getUpdatedAt, OffsetDateTime.now()));
    }

    /** 启动自愈：将服务异常重启后遗留在 {@code RUNNING} 状态的僵尸会话批量复位为 {@code IDLE} */
    public int resetOrphanedRunningSessions() {
        return sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getStatus, SessionStatus.RUNNING.name())
                .set(ChatSession::getStatus, SessionStatus.IDLE.name())
                .set(ChatSession::getUpdatedAt, OffsetDateTime.now()));
    }

    /**
     * 更新会话最近一次地图上下文快照。
     * 必须使用 {@code updateById} 实体更新（而非 {@code LambdaUpdateWrapper.set}），
     * 以确保 MyBatis-Plus 正确触发字段上的 {@code JsonbStringTypeHandler}，避免 PostgreSQL JSONB 列类型报错。
     */
    public void updateSessionMapContext(String sessionId, MapContextDto mapContext) {
        if (mapContext == null) {
            return;
        }
        String json = toJsonOrNull(mapContext);
        if (json == null) {
            return;
        }
        ChatSession patch = ChatSession.builder()
                .id(sessionId)
                .lastMapContext(json)
                .updatedAt(OffsetDateTime.now())
                .build();
        sessionMapper.updateById(patch);
    }

    /** 原子递增会话已完成问答轮次计数（单条 SQL 避免并发读改写丢更新） */
    public void incrementTurnCount(String sessionId) {
        sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getId, sessionId)
                .setSql("turn_count = COALESCE(turn_count, 0) + 1")
                .set(ChatSession::getUpdatedAt, OffsetDateTime.now()));
    }

    /** 按会话 ID 查询会话实体（内部服务使用，未命中返回 null） */
    public ChatSession findSessionById(String sessionId) {
        return sessionId == null || sessionId.isBlank() ? null : sessionMapper.selectById(sessionId);
    }

    /** 读取会话已持久化的上下文压缩摘要（若无则返回 null） */
    public String getContextSummary(String sessionId) {
        ChatSession session = findSessionById(sessionId);
        return session != null ? session.getContextSummary() : null;
    }

    /** 原子记录自动压缩产生的上下文摘要与压缩次数 */
    public void recordAutoCompaction(String sessionId, String summary) {
        OffsetDateTime now = OffsetDateTime.now();
        sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getId, sessionId)
                .set(ChatSession::getContextSummary, summary)
                .setSql("compacted_count = COALESCE(compacted_count, 0) + 1")
                .set(ChatSession::getLastCompactedAt, now)
                .set(ChatSession::getUpdatedAt, now));
    }

    /** 原子记录手动压缩产生的上下文摘要、已覆盖的最大消息 ID 及压缩次数 */
    public void saveManualCompaction(String sessionId, String summary, Long compactedUntilMsgId, OffsetDateTime compactedAt) {
        sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getId, sessionId)
                .set(ChatSession::getContextSummary, summary)
                .set(ChatSession::getCompactedUntilMsgId, compactedUntilMsgId)
                .setSql("compacted_count = COALESCE(compacted_count, 0) + 1")
                .set(ChatSession::getLastCompactedAt, compactedAt)
                .set(ChatSession::getUpdatedAt, compactedAt));
    }

    /**
     * 统一清理指定会话的 AgentScope 持久化状态（StateStore）与单例 ReActAgent 内存槽位缓存。
     * 在删除会话或手动压缩上下文后调用，防止残留旧对话状态。
     */
    public void clearAgentState(String sessionId, Long userId) {
        try {
            agentStateStore.delete(sessionId, "primary");
            if (userId != null) {
                agentStateStore.delete(sessionId, String.valueOf(userId));
            }
        } catch (Exception ex) {
            log.debug("Failed to clear AgentStateStore for session {}: {}", sessionId, ex.getMessage());
        }
        MapAgentFactory factory = agentFactoryProvider.getIfAvailable();
        if (factory != null) {
            factory.evictSessionStateCache(sessionId, userId);
        }
    }

    /** 删除当前用户拥有的会话及其关联历史消息，并同步清除 AgentScope 状态库与内存缓存 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteSession(Long userId, String sessionId) {
        requireOwnedSession(userId, sessionId);
        messageMapper.delete(new LambdaQueryWrapper<ChatMessage>().eq(ChatMessage::getSessionId, sessionId));
        sessionMapper.deleteById(sessionId);
        clearAgentState(sessionId, userId);
    }

    /** 校验会话归属权，若不属于当前登录用户则抛出 HTTP 403 {@link ErrorCode#ACCESS_DENIED} */
    private void verifyOwner(ChatSession session, Long userId) {
        if (session.getUserId() == null || !session.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, "无权访问其他用户的会话");
        }
    }

    /** 刷新会话的 {@code updated_at} 时间戳以维持历史列表按最近活跃排序 */
    private void touchSession(String sessionId) {
        sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getId, sessionId)
                .set(ChatSession::getUpdatedAt, OffsetDateTime.now()));
    }

    /** 将会话实体转换为前端列表展示 DTO */
    private SessionResponse toResponse(ChatSession s) {
        return new SessionResponse(
                s.getId(),
                s.getTitle(),
                s.getStatus(),
                s.getTurnCount() != null ? s.getTurnCount() : 0,
                s.getCompactedCount() != null ? s.getCompactedCount() : 0,
                s.getCreatedAt(),
                s.getUpdatedAt()
        );
    }

    /** 将消息实体转换为前端历史回放 DTO（自动反序列化工具调用、地图动作与 Token 统计） */
    private ChatMessageResponse toMessageResponse(ChatMessage m) {
        return new ChatMessageResponse(
                m.getId(),
                m.getSessionId(),
                m.getRole(),
                m.getContent(),
                m.getReasoningContent(),
                fromJsonOrEmpty(m.getToolCalls(), TOOL_CALLS_TYPE, Collections.emptyList()),
                fromJsonOrEmpty(m.getMapActions(), MAP_ACTIONS_TYPE, Collections.emptyList()),
                fromJsonOrEmpty(m.getTokenUsage(), USAGE_TYPE, null),
                m.getCreatedAt()
        );
    }

    /** 将对象序列化为 JSON 字符串；空对象、空集合或序列化失败时返回 {@code null} */
    private String toJsonOrNull(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> list && list.isEmpty()) {
            return null;
        }
        if (value instanceof Map<?, ?> map && map.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            log.warn("JSON serialization error: {}", ex.getMessage());
            return null;
        }
    }

    /** 安全反序列化 JSON 字符串，内容为空或格式损坏时返回指定兜底值 */
    private <T> T fromJsonOrEmpty(String json, TypeReference<T> ref, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return objectMapper.readValue(json, ref);
        } catch (Exception ex) {
            return fallback;
        }
    }

    /** 按最大长度截断字符串（用于规范会话标题长度） */
    private String truncate(String str, int maxLen) {
        return str.length() <= maxLen ? str : str.substring(0, maxLen);
    }
}
