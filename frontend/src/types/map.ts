// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { StyleSpecification } from 'maplibre-gl';

/** 路径规划支持的出行方式 */
export type RouteMode = 'driving' | 'walking' | 'bicycling' | 'transit';

/** 当前底图及 AI 叠加层的可编辑图层摘要（随 mapContext 上报给后端） */
export interface VisibleLayerSummary {
  id: string;
  type: string;
  source?: string;
  visibility?: 'visible' | 'none';
  paint?: Record<string, unknown>;
}

/** 画布当前已渲染的精简覆盖物摘要（供模型指代“第 2 个咖啡馆”或“刚才的路线”） */
export interface MapOverlaySummary {
  markers?: Array<{
    index: number;
    name: string;
    lng?: number;
    lat?: number;
    address?: string;
  }>;
  routes?: Array<{
    mode?: string;
    summary?: string;
    origin?: string;
    destination?: string;
  }>;
  polygons?: Array<{
    name: string;
  }>;
}

/** 每次对话请求附带的实时地图视口上下文快照，供后端零延迟读取地图状态 */
export interface MapContext {
  /** 当前地图中心点 [lng, lat] */
  center: [number, number];
  zoom: number;
  bearing: number;
  pitch: number;
  /** 当前可视范围 [[west, south], [east, north]] */
  bounds: [[number, number], [number, number]];
  visibleLayers: VisibleLayerSummary[];
  overlays?: MapOverlaySummary;
}

/** 存入 Redux 的可序列化地图视口状态（严禁在 Redux 存放 MapLibre 实例） */
export interface MapViewState {
  lng: number;
  lat: number;
  zoom: number;
  bearing: number;
  pitch: number;
}

/** 可切换底图源配置项 */
export interface BasemapOption {
  id: string;
  name: string;
  description: string;
  tag: string;
  style: string | StyleSpecification;
}

/** 图层样式更新描述 */
export interface LayerStyleSpec {
  layerId: string;
  paint?: Record<string, unknown>;
  layout?: Record<string, unknown>;
}

/** POI 点要素属性（用于地图 Popup 弹窗展示） */
export interface PoiFeatureProps {
  id?: string;
  name?: string;
  address?: string;
  type?: string;
  typecode?: string;
  category?: string;
  distance?: number | string;
  tel?: string;
  rating?: number | string;
  photoUrl?: string;
  city?: string;
  district?: string;
  [key: string]: unknown;
}

/** 路径要素及起终点属性 */
export interface RouteFeatureProps {
  mode?: RouteMode;
  role?: 'route' | 'origin' | 'destination' | 'waypoint' | 'segment';
  label?: string;
  name?: string;
  distanceMeters?: number;
  durationSeconds?: number;
  distanceText?: string;
  durationText?: string;
  instruction?: string;
  segmentType?: string;
  [key: string]: unknown;
}

/** 通用多边形区域要素属性 */
export interface PolygonFeatureProps {
  name?: string;
  description?: string;
  [key: string]: unknown;
}

/** 当前地图上已渲染的各类 AI 叠加要素计数 */
export interface MapOverlayStats {
  poiCount: number;
  routeCount: number;
  polygonCount: number;
  artifactCount: number;
}
