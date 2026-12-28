// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.enums;

import java.util.Locale;

/**
 * 长期记忆业务分类枚举。
 */
public enum MemoryCategory {
    /** 常用地点（家、公司、常驻城市及坐标） */
    LOCATION,
    /** 出行与检索偏好（默认交通方式、避开高速、评分偏好等） */
    PREFERENCE,
    /** 用户明确要求记住的收藏地点、行程约束与事实 */
    FACT;

    /** 宽松解析分类字符串，非法或为空时回退 {@link #FACT} */
    public static MemoryCategory parseOrDefault(String raw) {
        if (raw == null || raw.isBlank()) {
            return FACT;
        }
        try {
            return MemoryCategory.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return FACT;
        }
    }
}
