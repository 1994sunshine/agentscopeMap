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
 * 对话会话持久化实体（映射 {@code chat_session} 表，记录归属用户、运行状态、地图上下文快照、轮次计数与压缩摘要）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "chat_session", autoResultMap = true)
public class ChatSession {

    /** 会话唯一 ID（无连字符 UUID） */
    @TableId(type = IdType.INPUT)
    private String id;

    /** 会话所属用户 ID（用于多用户严格数据隔离） */
    @TableField("user_id")
    private Long userId;

    /** 会话标题（默认截取首轮提问前 40 字） */
    private String title;

    /** 运行状态：IDLE / RUNNING */
    private String status;

    /** 最近一次前端上报的地图视口与覆盖物快照（JSONB） */
    @TableField(value = "last_map_context", typeHandler = JsonbStringTypeHandler.class)
    private String lastMapContext;

    /** 当前会话已完成问答轮次（受 max-turns 上限保护） */
    @TableField("turn_count")
    private Integer turnCount;

    /** 早期历史轮次压缩后的结构化中文摘要 */
    @TableField("context_summary")
    private String contextSummary;

    /** 最近一次压缩覆盖到的最大消息 ID */
    @TableField("compacted_until_msg_id")
    private Long compactedUntilMsgId;

    /** 当前会话累计执行的上下文压缩次数 */
    @TableField("compacted_count")
    private Integer compactedCount;

    /** 最近一次上下文压缩时间 */
    @TableField("last_compacted_at")
    private OffsetDateTime lastCompactedAt;

    @TableField("created_at")
    private OffsetDateTime createdAt;

    @TableField("updated_at")
    private OffsetDateTime updatedAt;
}
