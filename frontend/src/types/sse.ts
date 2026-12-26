// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { FeatureCollection, GeoJSON } from 'geojson';
import type { MapContext, RouteMode } from './map';

/** 后端约定的标准 SSE 下行事件类型 */
export type SseEventType =
  | 'thinking'
  | 'text_delta'
  | 'tool_start'
  | 'tool_result'
  | 'map_action'
  | 'done'
  | 'error';

/** 深度思考流式增量事件负载 */
export interface ThinkingEventData {
  sessionId?: string;
  delta: string;
}

/** 助手正文流式增量事件负载 */
export interface TextDeltaEventData {
  sessionId?: string;
  delta: string;
}

/** 工具开始调用事件负载 */
export interface ToolStartEventData {
  toolCallId: string;
  toolName: string;
  displayName?: string;
  args?: Record<string, unknown>;
}

/** 工具执行完成事件负载 */
export interface ToolResultEventData {
  toolCallId: string;
  toolName: string;
  displayName?: string;
  success: boolean;
  summary?: string;
  durationMs?: number;
  data?: Record<string, unknown>;
}

/** 前端 MapLibre 支持执行的结构化地图指令类型 */
export type MapActionType =
  | 'FLY_TO'
  | 'SET_VIEW'
  | 'RENDER_MARKERS'
  | 'RENDER_ROUTE'
  | 'UPDATE_LAYER_STYLE'
  | 'RENDER_POLYGON'
  | 'LOAD_ARTIFACT'
  | 'CLEAR_OVERLAYS'
  | 'CLEAR_LAYERS';

/** 视角飞跃 / 视口切换指令负载 */
export interface FlyToPayload {
  center?: [number, number];
  lng?: number;
  lat?: number;
  zoom?: number;
  bearing?: number;
  pitch?: number;
  duration?: number;
  bbox?: [number, number, number, number];
}

/** POI / 地理编码点位落点指令负载 */
export interface RenderMarkersPayload {
  geojson?: FeatureCollection;
  markers?: Array<{
    id?: string;
    name?: string;
    lng: number;
    lat: number;
    address?: string;
    distance?: number | string;
    type?: string;
    photoUrl?: string;
    [key: string]: unknown;
  }>;
  bbox?: [number, number, number, number];
  title?: string;
  replace?: boolean;
  /** 为 true 时与当前地图已有 POI 点位去重叠加（用于同轮多步检索） */
  append?: boolean;
}

/** 多模式出行路径渲染指令负载 */
export interface RenderRoutePayload {
  mode?: RouteMode;
  geojson?: FeatureCollection;
  bbox?: [number, number, number, number];
  summary?: string;
  distanceMeters?: number;
  durationSeconds?: number;
  origin?: { name?: string; coordinates?: [number, number] };
  destination?: { name?: string; coordinates?: [number, number] };
}

/** 动态修改地图图层样式或显隐指令负载 */
export interface UpdateLayerStylePayload {
  layerId?: string;
  layer?: string;
  layerName?: string;
  paint?: Record<string, unknown>;
  layout?: Record<string, unknown>;
  property?: string;
  value?: unknown;
  color?: string;
  opacity?: number;
  visible?: boolean;
  lineWidth?: number;
}

/** 通用多边形区域高亮渲染指令负载 */
export interface RenderPolygonPayload {
  geojson?: GeoJSON;
  bbox?: [number, number, number, number];
  name?: string;
  description?: string;
}

/** 按需拉取大体积 GeoJSON 产物指令负载（避免大几何阻塞 SSE 通道） */
export interface LoadArtifactPayload {
  artifactId: string;
  targetAction?: MapActionType;
  renderType?: 'markers' | 'route' | 'polygon' | 'geojson';
  mode?: RouteMode;
  bbox?: [number, number, number, number];
  title?: string;
  url?: string;
}

export type MapActionPayload =
  | FlyToPayload
  | RenderMarkersPayload
  | RenderRoutePayload
  | UpdateLayerStylePayload
  | RenderPolygonPayload
  | LoadArtifactPayload
  | Record<string, unknown>;

/** SSE map_action 事件数据结构 */
export interface MapActionEventData {
  action: MapActionType;
  payload?: MapActionPayload;
  /** 兼容后端将字段平铺在事件顶层的结构 */
  [key: string]: unknown;
}

/** 单轮对话 Token 消耗统计 */
export interface TokenUsage {
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
}

/** SSE done 事件负载（整轮 ReAct 彻底完成） */
export interface DoneEventData {
  sessionId?: string;
  messageId?: string;
  usage?: TokenUsage;
}

/** SSE error 事件负载 */
export interface ErrorEventData {
  code?: string;
  message: string;
}

/** POST /api/v1/chat/stream 请求体 */
export interface ChatStreamRequest {
  sessionId: string;
  message: string;
  mapContext: MapContext | null;
  skillName?: string;
}

/** GET /api/v1/artifacts/{artifactId} 大产物拉取响应体 */
export interface ArtifactResponse {
  artifactId?: string;
  id?: string;
  type?: string;
  geojson?: GeoJSON;
  data?: GeoJSON | Record<string, unknown>;
  bbox?: [number, number, number, number];
  [key: string]: unknown;
}
