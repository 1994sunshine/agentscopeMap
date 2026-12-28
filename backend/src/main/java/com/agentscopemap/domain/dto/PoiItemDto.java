// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

/**
 * 强类型高德 POI 实体（统一使用目标地图坐标系 WGS84，彻底杜绝历史版本字段拼写错误与漏传 location 问题）。
 */
public record PoiItemDto(
        String id,
        String name,
        String address,
        String location,
        Double lng,
        Double lat,
        String type,
        String typecode,
        String distance,
        String city,
        String businessArea,
        String photoUrl,
        String rating,
        String cost
) {
}
