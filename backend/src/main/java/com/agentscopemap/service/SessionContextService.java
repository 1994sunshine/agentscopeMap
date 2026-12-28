// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.agentscopemap.agent.MapAgentFactory;
import com.agentscopemap.agent.context.ContextSummaryHelper;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.config.ContextProperties;
import com.agentscopemap.domain.dto.SessionContextResponse;
import com.agentscopemap.domain.entity.ChatMessage;
import com.agentscopemap.domain.entity.ChatSession;
import com.agentscopemap.domain.enums.SessionStatus;
import com.agentscopemap.mapper.ChatMessageMapper;
import com.agentscopemap.metrics.AgentMapMetrics;
import io.agentscope.core.model.Model;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 会话上下文指标查询与手动压缩服务。
 * 支持实时评估当前会话的轮次进度（上限 15 轮）与估算 Token 占用，并允许前端一键手动触发摘要压缩。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionContextService {

    private final SessionService sessionService;
    private final ChatMessageMapper messageMapper;
    private final ContextProperties contextProperties;
    private final ContextSummaryHelper summaryHelper;
    private final MapAgentFactory agentFactory;
    private final AgentMapMetrics metrics;

    /** 查询当前用户指定会话的上下文占用与压缩指标 */
    public SessionContextResponse getSessionContext(Long userId, String sessionId) {
        ChatSession session = sessionService.requireOwnedSession(userId, sessionId);
        List<ChatMessage> activeMessages = loadUncompactedMessages(session);
        return buildResponse(session, activeMessages);
    }

    /**
     * 手动执行会话上下文压缩：将历史早期轮次压缩为结构化中文摘要并持久化，
     * 同时清理 AgentScope StateStore 旧记忆，避免后续推理重复携带已压缩的原始消息。
     */
    public SessionContextResponse compactSession(Long userId, String sessionId) {
        ChatSession session = sessionService.requireOwnedSession(userId, sessionId);
        if (SessionStatus.RUNNING.name().equalsIgnoreCase(session.getStatus())) {
            throw new BusinessException(ErrorCode.SESSION_BUSY, "当前会话正在生成中，请稍候或中止后再执行上下文压缩");
        }

        List<ChatMessage> uncompacted = loadUncompactedMessages(session);
        if (uncompacted.isEmpty()) {
            return buildResponse(session, uncompacted);
        }

        // 手动压缩会同步清理 AgentScope StateStore 旧记忆，因此将全部未压缩消息并入结构化摘要，
        // 避免最近若干轮既未进摘要又被清出 StateStore 导致下一轮失忆（前端历史消息仍完整保留）
        Model model = null;
        try {
            model = agentFactory.getSharedModel();
        } catch (Exception ex) {
            log.debug("Model initialization skipped during manual compaction, using fallback summary: {}", ex.getMessage());
        }

        String mergedSummary = summaryHelper.summarizeChatMessages(model, session.getContextSummary(), uncompacted);
        Long compactedUntilId = uncompacted.get(uncompacted.size() - 1).getId();
        OffsetDateTime now = OffsetDateTime.now();

        sessionService.saveManualCompaction(sessionId, mergedSummary, compactedUntilId, now);
        metrics.recordContextCompaction("manual");
        sessionService.clearAgentState(sessionId, userId);

        ChatSession refreshed = sessionService.requireOwnedSession(userId, sessionId);
        log.info("Manually compacted session {} for user {}: compactedMessages={}",
                sessionId, userId, uncompacted.size());
        return buildResponse(refreshed, List.of());
    }

    /** 仅查询最近一次压缩位点之后尚未被折叠的增量消息 */
    private List<ChatMessage> loadUncompactedMessages(ChatSession session) {
        LambdaQueryWrapper<ChatMessage> wrapper = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, session.getId())
                .orderByAsc(ChatMessage::getId);
        if (session.getCompactedUntilMsgId() != null) {
            wrapper.gt(ChatMessage::getId, session.getCompactedUntilMsgId());
        }
        return messageMapper.selectList(wrapper);
    }

    /** 汇总当前轮次、Token 估算占比、压缩次数及是否触发 15 轮硬上限 */
    private SessionContextResponse buildResponse(ChatSession session, List<ChatMessage> activeMessages) {
        int turnCount = session.getTurnCount() != null ? session.getTurnCount() : 0;
        int maxTurns = Math.max(1, contextProperties.getMaxTurns());
        int tokenBudget = Math.max(1000, contextProperties.getAutoCompactTokenThreshold());
        int estimatedTokens = summaryHelper.estimateChatMessagesTokens(activeMessages, session.getContextSummary());
        double usageRatio = Math.min(1.0, Math.round((estimatedTokens * 1000.0) / tokenBudget) / 1000.0);
        int compactedCount = session.getCompactedCount() != null ? session.getCompactedCount() : 0;

        return new SessionContextResponse(
                session.getId(),
                turnCount,
                maxTurns,
                estimatedTokens,
                tokenBudget,
                usageRatio,
                compactedCount,
                session.getLastCompactedAt(),
                session.getContextSummary(),
                turnCount >= maxTurns
        );
    }
}
