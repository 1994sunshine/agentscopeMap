// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service.memory;

import com.agentscopemap.domain.entity.UserMemory;

import java.util.List;

/**
 * 长期记忆检索策略抽象接口。
 * <p>
 * 本期默认实现为 {@link KeywordTagMemoryRetrievalStrategy}（零额外模型依赖，基于分类意图 + 关键词/标签 + 重要度综合打分）。
 * <p>
 * TODO(Embedding): 二期引入向量语义检索时，新增 {@code HybridVectorMemoryRetrievalStrategy} 实现此接口：
 * <ol>
 *     <li>调用 OpenAI 兼容 {@code /v1/embeddings} 接口生成查询与记忆向量；</li>
 *     <li>在具备 {@code pgvector} 扩展的 PostgreSQL 中启用原生 {@code vector(1024)} + HNSW 检索，无插件环境自动回退 JSONB 余弦相似度；</li>
 *     <li>将向量余弦相似度与关键词/分类得分融合重排，通过 {@code @ConditionalOnProperty} 无缝替换默认 Bean。</li>
 * </ol>
 */
public interface MemoryRetrievalStrategy {

    /**
     * 针对指定用户的查询文本检索最相关的前 {@code topK} 条长期记忆。
     *
     * @param userId    所属用户 ID（必须严格限定在当前用户范围内）
     * @param queryText 本轮用户输入或检索词
     * @param topK      最大返回条数
     * @return 按相关性从高到低排序的记忆列表
     */
    List<UserMemory> retrieveTopK(Long userId, String queryText, int topK);
}
