// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.agentscopemap.agent.MapAgentService;
import com.agentscopemap.domain.dto.CancelRunResponse;
import com.agentscopemap.domain.dto.ChatStreamRequest;
import com.agentscopemap.security.AuthContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 流式对话与任务中止接口。
 * SSE 端点显式声明 {@code text/event-stream;charset=UTF-8}，确保中文流式分片无编码错乱。
 */
@Tag(name = "Chat Stream", description = "SSE 流式对话与任务中止接口")
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
public class ChatStreamController {

    private final MapAgentService mapAgentService;

    /** 发起单轮 SSE 流式对话（先在 HTTP 线程提取登录用户，再交由虚拟线程驱动 ReAct 推理） */
    @Operation(summary = "发起流式对话（返回 text/event-stream）")
    @PostMapping(value = "/stream", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter streamChat(@Valid @RequestBody ChatStreamRequest request) {
        // 在 HTTP 请求线程提取当前用户 ID，再交由异步虚拟线程执行
        Long userId = AuthContext.currentUserId();
        return mapAgentService.streamChat(userId, request);
    }

    /** 主动中止指定会话正在运行的流式任务并关闭 SSE 连接 */
    @Operation(summary = "主动中止当前会话正在运行的 Agent 流式任务")
    @PostMapping("/{sessionId}/cancel")
    public CancelRunResponse cancelRun(@PathVariable String sessionId) {
        Long userId = AuthContext.currentUserId();
        boolean cancelled = mapAgentService.cancelRun(userId, sessionId);
        return new CancelRunResponse(sessionId, cancelled);
    }
}
