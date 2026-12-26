// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { RouteMode } from '@/types/map';

/** AI 叠加层统一使用的 MapLibre GeoJSON 数据源 ID 常量 */
export const MAP_SOURCES = {
  AI_POI: 'ai-poi-source',
  AI_ROUTE: 'ai-route-source',
  AI_ROUTE_POINTS: 'ai-route-points-source',
  AI_POLYGON: 'ai-polygon-source',
  AI_ARTIFACT: 'ai-artifact-source',
} as const;

/** AI 叠加层统一使用的 MapLibre 图层 ID 常量（按 POI / 路径 / 多边形区域 / 大产物分层） */
export const MAP_LAYERS = {
  AI_POI_CLUSTERS: 'ai-poi-clusters',
  AI_POI_CLUSTER_COUNT: 'ai-poi-cluster-count',
  AI_POI_CIRCLE: 'ai-poi-circle',
  AI_POI_LABEL: 'ai-poi-label',

  AI_ROUTE_CASING: 'ai-route-casing',
  AI_ROUTE_LINE: 'ai-route-line',
  AI_ROUTE_POINTS_CIRCLE: 'ai-route-points-circle',
  AI_ROUTE_POINTS_LABEL: 'ai-route-points-label',

  AI_POLYGON_FILL: 'ai-polygon-fill',
  AI_POLYGON_OUTLINE: 'ai-polygon-outline',
  AI_POLYGON_LABEL: 'ai-polygon-label',

  AI_ARTIFACT_FILL: 'ai-artifact-fill',
  AI_ARTIFACT_LINE: 'ai-artifact-line',
  AI_ARTIFACT_POINT: 'ai-artifact-point',
} as const;

/** 所有 AI 叠加图层 ID 列表（清空图层时按逆序移除） */
export const AI_OVERLAY_LAYER_IDS: string[] = Object.values(MAP_LAYERS);
/** 所有 AI 叠加数据源 ID 列表 */
export const AI_OVERLAY_SOURCE_IDS: string[] = Object.values(MAP_SOURCES);

/** 四类出行方式的路线配色、描边底色与虚线样式配置 */
export const ROUTE_MODE_STYLES: Record<
  RouteMode,
  { color: string; casing: string; label: string; dasharray?: number[] }
> = {
  driving: {
    color: '#2563EB',
    casing: '#DBEAFE',
    label: '驾车路线',
  },
  walking: {
    color: '#10B981',
    casing: '#D1FAE5',
    label: '步行路线',
    dasharray: [2, 1.4],
  },
  bicycling: {
    color: '#F97316',
    casing: '#FFEDD5',
    label: '骑行路线',
  },
  transit: {
    color: '#8B5CF6',
    casing: '#EDE9FE',
    label: '公交/地铁',
  },
};
