// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import * as turf from '@turf/turf';
import type { Feature, FeatureCollection, GeoJSON, Point } from 'geojson';
import type maplibregl from 'maplibre-gl';
import type { MapContext, MapOverlaySummary, VisibleLayerSummary } from '@/types/map';
import { mapRegistry } from '@/utils/mapRegistry';

/** 边界框四元组 [minLng, minLat, maxLng, maxLat] */
export type BboxTuple = [number, number, number, number];

/** 使用 Turf 计算 GeoJSON 几何体的最小外接矩形（bbox） */
export function computeBbox(geojson: GeoJSON): BboxTuple | null {
  try {
    const raw = turf.bbox(geojson);
    if (raw.length >= 4 && raw.every((n) => Number.isFinite(n))) {
      return [raw[0], raw[1], raw[2], raw[3]];
    }
    return null;
  } catch {
    return null;
  }
}

/**
 * 安全缩放地图至目标 bbox 或 GeoJSON 范围：
 * 对单点或退化范围自动改用 flyTo(zoom>=15)，避免 fitBounds 放大至极限层级。
 */
export function safeFitBounds(
  map: maplibregl.Map,
  target: BboxTuple | GeoJSON | null | undefined,
  padding = 64
): void {
  if (!target) return;

  const box: BboxTuple | null = Array.isArray(target) ? target : computeBbox(target);
  if (!box) return;

  const [minLng, minLat, maxLng, maxLat] = box;
  if (![minLng, minLat, maxLng, maxLat].every((n) => Number.isFinite(n))) {
    return;
  }

  const isSinglePoint = Math.abs(maxLng - minLng) < 1e-5 && Math.abs(maxLat - minLat) < 1e-5;
  if (isSinglePoint) {
    map.flyTo({
      center: [minLng, minLat],
      zoom: Math.max(map.getZoom(), 15),
      duration: 900,
    });
    return;
  }

  try {
    map.fitBounds(
      [
        [minLng, minLat],
        [maxLng, maxLat],
      ],
      {
        padding,
        maxZoom: 16.5,
        duration: 900,
      }
    );
  } catch {
    // 忽略非法边界框异常
  }
}

/** 格式化距离文本（满 1000 米自动换算为公里） */
export function formatDistance(meters?: number | string): string {
  if (meters == null || meters === '') return '';
  const num = Number(meters);
  if (!Number.isFinite(num)) return String(meters);
  if (num >= 1000) {
    return `${(num / 1000).toFixed(2)} 公里`;
  }
  return `${Math.round(num)} 米`;
}

/** 格式化预计耗时文本（秒转分钟/小时） */
export function formatDuration(seconds?: number): string {
  if (seconds == null || !Number.isFinite(seconds)) return '';
  const mins = Math.round(seconds / 60);
  if (mins < 60) return `约 ${Math.max(1, mins)} 分钟`;
  const hrs = Math.floor(mins / 60);
  const rem = mins % 60;
  return rem > 0 ? `约 ${hrs} 小时 ${rem} 分钟` : `约 ${hrs} 小时`;
}

/**
 * 采集当前样式中可供大模型查询/调整的图层摘要：
 * 优先保留全部 AI 叠加层并截取前 35 个底图图层以控制上下文体积。
 */
export function getEditableLayerSummaries(map: maplibregl.Map): VisibleLayerSummary[] {
  try {
    const style = map.getStyle();
    if (!style || !Array.isArray(style.layers)) return [];

    // 优先保留 AI 图层并限制底图图层上报数量，避免 mapContext 过大
    const layers = style.layers;
    const aiLayers = layers.filter((layer) => layer.id.startsWith('ai-'));
    const baseLayers = layers
      .filter((layer) => !layer.id.startsWith('ai-'))
      .slice(0, 35);

    return [...aiLayers, ...baseLayers].map((layer) => {
      const visibility =
        layer.layout && 'visibility' in layer.layout && layer.layout.visibility === 'none'
          ? 'none'
          : 'visible';

      const summary: VisibleLayerSummary = {
        id: layer.id,
        type: layer.type,
        visibility,
      };
      if ('source' in layer && typeof layer.source === 'string') {
        summary.source = layer.source;
      }
      if (layer.paint && typeof layer.paint === 'object') {
        summary.paint = { ...(layer.paint as Record<string, unknown>) };
      }
      return summary;
    });
  } catch {
    return [];
  }
}

/**
 * 从当前画布已记录的 AI 叠加动作中提炼精简覆盖物摘要（严禁携带完整折线坐标，最多 15 点 / 3 路线 / 3 区域），
 * 方便用户使用“把第 2 个咖啡馆设为终点”等自然语言指代地图要素。
 */
function collectOverlaySummary(): MapOverlaySummary | undefined {
  const actions = mapRegistry.getOverlayActions();
  if (!actions.length) return undefined;

  let markers: NonNullable<MapOverlaySummary['markers']> = [];
  const routes: NonNullable<MapOverlaySummary['routes']> = [];
  const polygons: NonNullable<MapOverlaySummary['polygons']> = [];

  for (const event of actions) {
    const payload = (event.payload || event) as Record<string, unknown>;
    if (event.action === 'RENDER_MARKERS') {
      const nextMarkers: NonNullable<MapOverlaySummary['markers']> = [];
      const fc = payload.geojson as FeatureCollection | undefined;
      if (fc?.type === 'FeatureCollection' && Array.isArray(fc.features)) {
        fc.features.slice(0, 15).forEach((f: Feature, idx: number) => {
          if (f.geometry?.type !== 'Point') return;
          const coords = (f.geometry as Point).coordinates;
          const props = (f.properties || {}) as Record<string, unknown>;
          nextMarkers.push({
            index: typeof props.index === 'number' ? props.index : idx + 1,
            name: String(props.name || `点位 ${idx + 1}`),
            lng: typeof coords[0] === 'number' ? Number(coords[0].toFixed(6)) : undefined,
            lat: typeof coords[1] === 'number' ? Number(coords[1].toFixed(6)) : undefined,
            address: typeof props.address === 'string' ? props.address : undefined,
          });
        });
      }
      if (nextMarkers.length > 0) {
        markers = nextMarkers;
      }
    } else if (event.action === 'RENDER_ROUTE') {
      const mode = typeof payload.mode === 'string' ? payload.mode : 'route';
      const dist = typeof payload.distanceMeters === 'number' ? formatDistance(payload.distanceMeters) : '';
      const dur = typeof payload.durationSeconds === 'number' ? formatDuration(payload.durationSeconds) : '';
      const summary =
        typeof payload.summary === 'string'
          ? payload.summary
          : [dist, dur].filter(Boolean).join(' / ') || undefined;
      const originObj = payload.origin as { name?: string } | undefined;
      const destObj = payload.destination as { name?: string } | undefined;
      routes.push({
        mode,
        summary,
        origin: originObj?.name,
        destination: destObj?.name,
      });
    } else if (event.action === 'RENDER_POLYGON') {
      const name = typeof payload.name === 'string' ? payload.name : '目标区域';
      polygons.push({ name });
    }
  }

  const trimmedRoutes = routes.slice(-3);
  const trimmedPolygons = polygons.slice(-3);
  if (!markers.length && !trimmedRoutes.length && !trimmedPolygons.length) {
    return undefined;
  }
  return {
    ...(markers.length ? { markers } : {}),
    ...(trimmedRoutes.length ? { routes: trimmedRoutes } : {}),
    ...(trimmedPolygons.length ? { polygons: trimmedPolygons } : {}),
  };
}

/** 采集当前 MapLibre 视口中心点、缩放、方位角、倾角、视野范围、图层摘要及精简覆盖物，随对话请求上报 */
export function collectMapContext(map: maplibregl.Map | null): MapContext | null {
  if (!map) return null;
  try {
    const center = map.getCenter();
    const bounds = map.getBounds();
    const overlays = collectOverlaySummary();
    return {
      center: [Number(center.lng.toFixed(6)), Number(center.lat.toFixed(6))],
      zoom: Number(map.getZoom().toFixed(2)),
      bearing: Number(map.getBearing().toFixed(1)),
      pitch: Number(map.getPitch().toFixed(1)),
      bounds: [
        [Number(bounds.getWest().toFixed(6)), Number(bounds.getSouth().toFixed(6))],
        [Number(bounds.getEast().toFixed(6)), Number(bounds.getNorth().toFixed(6))],
      ],
      visibleLayers: getEditableLayerSummaries(map),
      ...(overlays ? { overlays } : {}),
    };
  } catch {
    return null;
  }
}
