// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service.memory;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.agentscopemap.domain.entity.UserMemory;
import com.agentscopemap.domain.enums.MemoryCategory;
import com.agentscopemap.mapper.UserMemoryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一期默认长期记忆检索实现：基于 PostgreSQL 单用户记忆集执行
 * “地理/出行意图加权 + 中文/英文关键词与标签命中 + 重要度 + 访问新鲜度”综合打分。
 * <p>
 * 单用户上限 100 条记录，内存排序耗时 &lt; 1ms，零外部模型与插件依赖。
 */
@Component
@RequiredArgsConstructor
public class KeywordTagMemoryRetrievalStrategy implements MemoryRetrievalStrategy {

    /** 提取字母数字与连续中文词段正则（长度 ≥ 2） */
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[a-zA-Z0-9]{2,}|[\\u4e00-\\u9fa5]{2,}");

    /** 触发“常用地点（LOCATION）”加权的地理/通勤意图触发词 */
    private static final List<String> LOCATION_INTENT_KEYWORDS = List.of(
            "家", "公司", "上班", "下班", "回家", "出发", "常驻", "住址", "通勤", "附近", "周边", "去", "到"
    );

    /** 触发“出行与检索偏好（PREFERENCE）”加权的路线/推荐意图触发词 */
    private static final List<String> PREFERENCE_INTENT_KEYWORDS = List.of(
            "路线", "怎么去", "怎么走", "规划", "推荐", "餐厅", "咖啡", "酒店", "骑行", "驾车", "公交", "地铁", "步行", "避开", "偏好"
    );

    private final UserMemoryMapper userMemoryMapper;

    /** 按当前用户拉取记忆全集，综合意图加权与关键词命中打分后返回相关性最高的 Top-K 记忆 */
    @Override
    public List<UserMemory> retrieveTopK(Long userId, String queryText, int topK) {
        if (userId == null || topK <= 0) {
            return List.of();
        }
        List<UserMemory> allMemories = userMemoryMapper.selectList(
                new LambdaQueryWrapper<UserMemory>()
                        .eq(UserMemory::getUserId, userId)
                        .orderByDesc(UserMemory::getImportance)
                        .orderByDesc(UserMemory::getUpdatedAt)
        );
        if (allMemories.isEmpty()) {
            return List.of();
        }

        String normalizedQuery = queryText != null ? queryText.trim().toLowerCase(Locale.ROOT) : "";
        Set<String> queryTerms = extractQueryTerms(normalizedQuery);
        boolean hasLocationIntent = containsAny(normalizedQuery, LOCATION_INTENT_KEYWORDS);
        boolean hasPreferenceIntent = containsAny(normalizedQuery, PREFERENCE_INTENT_KEYWORDS);
        OffsetDateTime now = OffsetDateTime.now();

        List<ScoredMemory> scored = new ArrayList<>(allMemories.size());
        for (UserMemory memory : allMemories) {
            double score = computeScore(memory, normalizedQuery, queryTerms, hasLocationIntent, hasPreferenceIntent, now);
            if (score > 0.0) {
                scored.add(new ScoredMemory(memory, score));
            }
        }

        scored.sort(Comparator.comparingDouble(ScoredMemory::score).reversed());
        return scored.stream()
                .limit(topK)
                .map(ScoredMemory::memory)
                .toList();
    }

    /**
     * 计算单条记忆与当前查询的综合相关性分值：
     * 引入最低相关性门控——非空查询既未命中意图触发词又未命中任何标题/标签/内容词段时返回 0（过滤无关闲聊）。
     */
    private double computeScore(
            UserMemory memory,
            String normalizedQuery,
            Set<String> queryTerms,
            boolean hasLocationIntent,
            boolean hasPreferenceIntent,
            OffsetDateTime now
    ) {
        String category = memory.getCategory() != null ? memory.getCategory() : MemoryCategory.FACT.name();
        String titleLower = safeLower(memory.getTitle());
        String tagsLower = safeLower(memory.getTags());
        String contentLower = safeLower(memory.getContent());

        double relevanceScore = 0.0;
        if (MemoryCategory.LOCATION.name().equalsIgnoreCase(category) && hasLocationIntent) {
            relevanceScore += 5.0;
        } else if (MemoryCategory.PREFERENCE.name().equalsIgnoreCase(category) && hasPreferenceIntent) {
            relevanceScore += 4.5;
        }

        if (!normalizedQuery.isEmpty()) {
            if (!titleLower.isEmpty() && normalizedQuery.contains(titleLower)) {
                relevanceScore += 8.0;
            }
            for (String tag : splitTags(tagsLower)) {
                if (normalizedQuery.contains(tag)) {
                    relevanceScore += 6.0;
                }
            }
            for (String term : queryTerms) {
                if (titleLower.contains(term)) {
                    relevanceScore += 4.0;
                }
                if (tagsLower.contains(term)) {
                    relevanceScore += 3.5;
                }
                if (contentLower.contains(term)) {
                    relevanceScore += 2.0;
                }
            }
            // 相关性门控：非空查询未命中任何关键词/标签/意图时跳过注入，避免闲聊携带无关记忆浪费 Token
            if (relevanceScore <= 0.0) {
                return 0.0;
            }
        }

        double score = relevanceScore + (memory.getImportance() != null ? memory.getImportance() : 3) * 1.2;
        if (memory.getUpdatedAt() != null) {
            long ageDays = Math.max(0L, Duration.between(memory.getUpdatedAt(), now).toDays());
            score += Math.max(0.0, 1.5 - (ageDays * 0.05));
        }
        return score;
    }

    /** 从查询语句中提取中英文词段，并对长中文片段补充 2-gram 子串以提升无分词器召回率 */
    private Set<String> extractQueryTerms(String normalizedQuery) {
        Set<String> terms = new LinkedHashSet<>();
        if (normalizedQuery == null || normalizedQuery.isEmpty()) {
            return terms;
        }
        Matcher matcher = TOKEN_PATTERN.matcher(normalizedQuery);
        while (matcher.find()) {
            String segment = matcher.group();
            terms.add(segment);
            // 对较长中文连续片段生成 2-gram，提高无分词器下的中文语义子串命中率
            if (segment.length() >= 3 && segment.charAt(0) > 127) {
                int maxBigrams = Math.min(segment.length() - 1, 16);
                for (int i = 0; i < maxBigrams; i++) {
                    terms.add(segment.substring(i, i + 2));
                }
            }
        }
        return terms;
    }

    /** 按中英文逗号、分号与空白拆分标签列表 */
    private List<String> splitTags(String tagsLower) {
        if (tagsLower.isEmpty()) {
            return List.of();
        }
        String[] parts = tagsLower.split("[,，;；\\s]+");
        List<String> list = new ArrayList<>();
        for (String part : parts) {
            if (!part.isBlank()) {
                list.add(part.trim());
            }
        }
        return list;
    }

    /** 判断文本是否命中任意一个意图触发词 */
    private boolean containsAny(String text, List<String> keywords) {
        if (text.isEmpty()) {
            return false;
        }
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    /** 安全去除空白并转为小写字符串（空值返回空串） */
    private String safeLower(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private record ScoredMemory(UserMemory memory, double score) {
    }
}
