// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 多用户长期记忆配置项。
 * <p>
 * TODO(Embedding): 二期引入向量语义检索时，可在此类或独立 EmbeddingProperties 中扩展
 * {@code embedding.enabled}、{@code embedding.base-url}、{@code embedding.api-key}、{@code embedding.model}。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.memory")
public class MemoryProperties {

    /** 是否启用长期记忆检索与写入 */
    private boolean enabled = true;

    /** 单轮自动召回的最大记忆条数 */
    private int topK = 5;

    /** 单用户允许保留的最大记忆条数（超出后按重要度与访问时间淘汰） */
    private int maxPerUser = 100;

    /** 注入到系统提示词中的长期记忆最大总字符数 */
    private int maxInjectChars = 1200;
}
