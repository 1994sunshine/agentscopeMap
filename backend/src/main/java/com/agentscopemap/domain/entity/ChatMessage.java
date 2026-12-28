// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.agentscopemap.config.JsonbStringTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * 对话消息持久化实体（映射 {@code chat_message} 表，存储每轮问答文本、思考链、工具调用与地图动作 JSONB 快照）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "chat_message", autoResultMap = true)
public class ChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属会话 ID */
    @TableField("session_id")
    private String sessionId;

    /** 消息角色：user / assistant */
    private String role;

    /** 消息正文内容 */
    private String content;

    /** 助手深度思考内容（可选） */
    @TableField("reasoning_content")
    private String reasoningContent;

    /** 本轮工具调用入参与摘要列表（JSONB） */
    @TableField(value = "tool_calls", typeHandler = JsonbStringTypeHandler.class)
    private String toolCalls;

    /** 本轮触发的前端地图指令快照（JSONB，用于刷新/切换会话重放） */
    @TableField(value = "map_actions", typeHandler = JsonbStringTypeHandler.class)
    private String mapActions;

    /** 本轮大模型 Token 消耗统计（JSONB） */
    @TableField(value = "token_usage", typeHandler = JsonbStringTypeHandler.class)
    private String tokenUsage;

    /** 消息落库时间 */
    @TableField("created_at")
    private OffsetDateTime createdAt;
}
