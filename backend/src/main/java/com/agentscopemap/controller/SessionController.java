// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.agentscopemap.domain.dto.ChatMessageResponse;
import com.agentscopemap.domain.dto.CreateSessionRequest;
import com.agentscopemap.domain.dto.SessionContextResponse;
import com.agentscopemap.domain.dto.SessionResponse;
import com.agentscopemap.security.AuthContext;
import com.agentscopemap.service.SessionContextService;
import com.agentscopemap.service.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 多轮会话管理 REST 控制器，支持会话创建、列表查询、历史消息（含地图动作快照）回放与删除。
 */
@Tag(name = "Sessions", description = "对话会话与历史消息管理接口")
@RestController
@RequestMapping("/api/v1/sessions")
@RequiredArgsConstructor
public class SessionController {

    private final SessionService sessionService;
    private final SessionContextService sessionContextService;

    /** 为当前登录用户创建一个新的空白地图对话会话 */
    @Operation(summary = "创建新会话")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SessionResponse createSession(@RequestBody(required = false) CreateSessionRequest request) {
        String title = request != null ? request.getTitle() : null;
        return sessionService.createSession(AuthContext.currentUserId(), title);
    }

    /** 按最近活跃时间倒序分页查询当前用户的历史会话列表 */
    @Operation(summary = "分页查询当前用户的历史会话列表")
    @GetMapping
    public List<SessionResponse> listSessions(
            @RequestParam(defaultValue = "30") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        return sessionService.listSessions(AuthContext.currentUserId(), limit, offset);
    }

    /** 拉取指定会话的完整历史消息、工具记录与地图动作快照（供页面刷新与重放） */
    @Operation(summary = "获取指定会话的历史消息与地图动作快照")
    @GetMapping("/{sessionId}/messages")
    public List<ChatMessageResponse> getSessionMessages(@PathVariable String sessionId) {
        return sessionService.getMessages(AuthContext.currentUserId(), sessionId);
    }

    /** 查询指定会话当前的问答轮次进度、估算 Token 占用与压缩状态 */
    @Operation(summary = "查询指定会话的上下文轮次进度与压缩状态")
    @GetMapping("/{sessionId}/context")
    public SessionContextResponse getSessionContext(@PathVariable String sessionId) {
        return sessionContextService.getSessionContext(AuthContext.currentUserId(), sessionId);
    }

    /** 手动触发指定会话的上下文摘要压缩（会话运行中时拒绝返回 409） */
    @Operation(summary = "手动触发会话上下文摘要压缩")
    @PostMapping("/{sessionId}/compact")
    public SessionContextResponse compactSession(@PathVariable String sessionId) {
        return sessionContextService.compactSession(AuthContext.currentUserId(), sessionId);
    }

    /** 删除当前用户拥有的指定会话、关联消息及 AgentScope 状态库记录 */
    @Operation(summary = "删除指定会话及其历史消息和状态")
    @DeleteMapping("/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSession(@PathVariable String sessionId) {
        sessionService.deleteSession(AuthContext.currentUserId(), sessionId);
    }
}
