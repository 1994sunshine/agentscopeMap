// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent.context;

import com.agentscopemap.agent.StreamEventBridge;
import com.agentscopemap.domain.dto.MapContextDto;
import lombok.Getter;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单轮对话执行上下文。
 * 通过 AgentScope 2.1 的 {@code RuntimeContext} 自动注入到各 {@code @Tool} 与 {@code MiddlewareBase} 中，
 * 无需使用 ThreadLocal 即可在虚拟线程与响应式流之间安全传递用户身份、会话信息、实时地图快照、
 * 历史摘要、召回长期记忆、指定技能及 SSE 推送通道。
 */
@Getter
public class MapTurnContext {

    /** 当前登录用户 ID（用于长期记忆等工具的多用户强隔离） */
    private final Long userId;

    /** 当前会话唯一标识 */
    private final String sessionId;

    /** 前端在本次请求中上报的实时地图视图与图层快照 */
    private final MapContextDto mapContext;

    /** 绑定本次请求 SSE 流的事件推送桥接器 */
    private final StreamEventBridge eventBridge;

    /** 当前会话已持久化的早期历史压缩摘要（可选） */
    private final String contextSummary;

    /** 用户本轮显式指定的地图技能名称（可选，已通过技能目录校验） */
    private final String activeSkillName;

    /** 本轮自动召回的当前用户跨会话长期记忆文本（可选） */
    private final String longTermMemories;

    /** 本轮已下发 RENDER_MARKERS 次数（首批次覆写旧点位，同轮后续批次自动附带 append=true 叠加展示） */
    private final AtomicInteger markerEmitCount = new AtomicInteger(0);

    public MapTurnContext(String sessionId, MapContextDto mapContext, StreamEventBridge eventBridge) {
        this(null, sessionId, mapContext, eventBridge, null, null, null);
    }

    public MapTurnContext(Long userId, String sessionId, MapContextDto mapContext, StreamEventBridge eventBridge) {
        this(userId, sessionId, mapContext, eventBridge, null, null, null);
    }

    public MapTurnContext(
            Long userId,
            String sessionId,
            MapContextDto mapContext,
            StreamEventBridge eventBridge,
            String contextSummary,
            String activeSkillName,
            String longTermMemories
    ) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.mapContext = mapContext;
        this.eventBridge = eventBridge;
        this.contextSummary = contextSummary;
        this.activeSkillName = activeSkillName;
        this.longTermMemories = longTermMemories;
    }

    /** 获取并递增本轮点位下发序号（0 表示本轮首次下发，>0 表示同轮多步协作应叠加展示） */
    public int nextMarkerEmitIndex() {
        return markerEmitCount.getAndIncrement();
    }
}
