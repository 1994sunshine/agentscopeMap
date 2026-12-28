// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 创建或更新用户长期记忆请求 DTO。
 */
@Data
public class MemoryRequest {

    /** 记忆分类：LOCATION / PREFERENCE / FACT（默认 FACT） */
    private String category;

    @NotBlank(message = "记忆标题不能为空")
    @Size(max = 120, message = "记忆标题不能超过 120 字符")
    private String title;

    @NotBlank(message = "记忆内容不能为空")
    @Size(max = 1000, message = "记忆内容不能超过 1000 字符")
    private String content;

    @Size(max = 255, message = "标签总长度不能超过 255 字符")
    private String tags;

    private Map<String, Object> metadata;

    @Min(value = 1, message = "重要度最小为 1")
    @Max(value = 5, message = "重要度最大为 5")
    private Integer importance;
}
