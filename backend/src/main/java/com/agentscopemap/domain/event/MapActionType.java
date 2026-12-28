// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.event;

/**
 * 驱动前端 MapLibre 执行地图渲染与视角操控的结构化指令类型。
 */
public enum MapActionType {
    /** 批量渲染 POI / 地理编码标记点 */
    RENDER_MARKERS,
    /** 渲染驾车/步行/骑行/公交路径与起终点 */
    RENDER_ROUTE,
    /** 平滑飞行定位或调整中心点、缩放、倾角与方位角 */
    FLY_TO,
    /** 动态修改指定图层的颜色、透明度或可见性 */
    UPDATE_LAYER_STYLE,
    /** 指示前端按需拉取超过 200KB 阈值的大体积 GeoJSON 产物 */
    LOAD_ARTIFACT,
    /** 清空动态叠加图层 */
    CLEAR_LAYERS
}
