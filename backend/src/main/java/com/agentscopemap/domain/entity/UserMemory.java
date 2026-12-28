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
 * 用户跨会话长期记忆实体（按 {@code user_id} 严格隔离）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "user_memory", autoResultMap = true)
public class UserMemory {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private Long userId;

    /** 记忆分类：LOCATION / PREFERENCE / FACT */
    private String category;

    /** 记忆短标题（同用户同分类下唯一，用于去重覆盖） */
    private String title;

    /** 记忆正文内容 */
    private String content;

    /** 检索标签（逗号分隔） */
    private String tags;

    /** 结构化扩展字段（如经纬度、城市、别名），PostgreSQL 存储为 JSONB */
    @TableField(value = "metadata", typeHandler = JsonbStringTypeHandler.class)
    private String metadata;

    /** 重要度权重（1~5） */
    private Integer importance;

    @TableField("access_count")
    private Integer accessCount;

    @TableField("last_accessed_at")
    private OffsetDateTime lastAccessedAt;

    @TableField("created_at")
    private OffsetDateTime createdAt;

    @TableField("updated_at")
    private OffsetDateTime updatedAt;
}
