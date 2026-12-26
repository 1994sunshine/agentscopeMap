// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import maplibregl from 'maplibre-gl';
import type { Feature, FeatureCollection, GeoJSON, LineString, MultiLineString, Point } from 'geojson';
import {
  AI_OVERLAY_LAYER_IDS,
  AI_OVERLAY_SOURCE_IDS,
  MAP_LAYERS,
  MAP_SOURCES,
  ROUTE_MODE_STYLES,
} from '@/constants/mapLayers';
import type {
  FlyToPayload,
  LoadArtifactPayload,
  MapActionEventData,
  RenderMarkersPayload,
  RenderPolygonPayload,
  RenderRoutePayload,
  UpdateLayerStylePayload,
} from '@/types/sse';
import type {
  MapOverlayStats,
  PoiFeatureProps,
  PolygonFeatureProps,
  RouteFeatureProps,
  RouteMode,
} from '@/types/map';
import { getArtifact } from '@/apis/artifact';
import { safeFitBounds } from './geoHelper';
import { mapRegistry } from './mapRegistry';
import {
  buildPoiPopupHtml,
  buildPolygonPopupHtml,
  buildRoutePopupHtml,
} from '@/components/MapCanvas/MapPopupContent';

/** 单条地图动作执行结果 */
export interface MapActionExecResult {
  ok: boolean;
  message?: string;
  overlayStats?: Partial<MapOverlayStats>;
}

/** 记录已绑定点击/悬浮交互事件的地图实例，避免重复注册监听器 */
const interactiveLayersBound = new WeakSet<maplibregl.Map>();

/**
 * 校验当前底图样式是否配置了字体字形源（glyphs）。
 * 栅格底图（如 Carto / OSM）通常无 glyphs，添加含 text-field 的 symbol 图层会触发 MapLibre 运行时报错，
 * 因此所有文字标注层添加前均须先做此守卫检查。
 */
function hasStyleGlyphs(map: maplibregl.Map): boolean {
  try {
    const style = map.getStyle();
    return Boolean(style && style.glyphs);
  } catch {
    return false;
  }
}

/** 安全移除指定 MapLibre 图层（不存在时静默跳过） */
function removeLayerSafe(map: maplibregl.Map, layerId: string) {
  if (map.getLayer(layerId)) {
    map.removeLayer(layerId);
  }
}

/** 安全移除指定 MapLibre 数据源（不存在时静默跳过） */
function removeSourceSafe(map: maplibregl.Map, sourceId: string) {
  if (map.getSource(sourceId)) {
    map.removeSource(sourceId);
  }
}

/** 将 FeatureCollection / Feature / Geometry 统一归一化为 FeatureCollection */
function normalizeToFeatureCollection(input?: GeoJSON | null): FeatureCollection {
  if (!input) {
    return { type: 'FeatureCollection', features: [] };
  }
  if (input.type === 'FeatureCollection') {
    return input;
  }
  if (input.type === 'Feature') {
    return { type: 'FeatureCollection', features: [input] };
  }
  return {
    type: 'FeatureCollection',
    features: [{ type: 'Feature', properties: {}, geometry: input }],
  };
}

/** 为 AI 叠加图层（POI 点、路径线/起终点、规划地块、大产物）绑定统一点击弹窗与手型光标交互 */
function ensureInteractiveHandlers(map: maplibregl.Map) {
  if (interactiveLayersBound.has(map)) return;
  interactiveLayersBound.add(map);

  const clickableLayers = [
    MAP_LAYERS.AI_POI_CIRCLE,
    MAP_LAYERS.AI_ROUTE_LINE,
    MAP_LAYERS.AI_ROUTE_POINTS_CIRCLE,
    MAP_LAYERS.AI_POLYGON_FILL,
    MAP_LAYERS.AI_ARTIFACT_POINT,
    MAP_LAYERS.AI_ARTIFACT_LINE,
    MAP_LAYERS.AI_ARTIFACT_FILL,
  ];

  map.on('click', (e) => {
    const existingClickable = clickableLayers.filter((id) => Boolean(map.getLayer(id)));
    if (existingClickable.length === 0) return;

    const features = map.queryRenderedFeatures(e.point, { layers: existingClickable });
    if (!features.length) return;

    const top = features[0];
    const layerId = top.layer.id;
    const props = (top.properties || {}) as Record<string, unknown>;

    if (layerId === MAP_LAYERS.AI_POI_CIRCLE || layerId === MAP_LAYERS.AI_ARTIFACT_POINT) {
      const coords =
        top.geometry.type === 'Point'
          ? (top.geometry.coordinates as [number, number])
          : ([e.lngLat.lng, e.lngLat.lat] as [number, number]);
      const popup = new maplibregl.Popup({ offset: 14, maxWidth: '300px' })
        .setLngLat(coords)
        .setHTML(buildPoiPopupHtml(props as PoiFeatureProps, coords))
        .addTo(map);
      mapRegistry.setActivePopup(popup);
      return;
    }

    if (layerId === MAP_LAYERS.AI_ROUTE_LINE || layerId === MAP_LAYERS.AI_ROUTE_POINTS_CIRCLE) {
      const popup = new maplibregl.Popup({ offset: 12, maxWidth: '280px' })
        .setLngLat(e.lngLat)
        .setHTML(buildRoutePopupHtml(props as RouteFeatureProps))
        .addTo(map);
      mapRegistry.setActivePopup(popup);
      return;
    }

    if (layerId === MAP_LAYERS.AI_POLYGON_FILL || layerId === MAP_LAYERS.AI_ARTIFACT_FILL) {
      const popup = new maplibregl.Popup({ offset: 10, maxWidth: '300px' })
        .setLngLat(e.lngLat)
        .setHTML(buildPolygonPopupHtml(props as PolygonFeatureProps))
        .addTo(map);
      mapRegistry.setActivePopup(popup);
    }
  });

  map.on('mousemove', (e) => {
    const existingClickable = clickableLayers.filter((id) => Boolean(map.getLayer(id)));
    if (existingClickable.length === 0) return;
    const features = map.queryRenderedFeatures(e.point, { layers: existingClickable });
    map.getCanvas().style.cursor = features.length > 0 ? 'pointer' : '';
  });
}

/** 提取地图动作负载（兼容 payload 子对象与平铺顶层字段两种格式） */
function getActionPayload<T>(event: MapActionEventData): T {
  if (event.payload && typeof event.payload === 'object') {
    return event.payload as T;
  }
  return event as unknown as T;
}

/** 处理 FLY_TO / SET_VIEW：平滑飞跃至指定坐标/视角或自动适配 bbox */
function handleFlyTo(map: maplibregl.Map, payload: FlyToPayload): MapActionExecResult {
  if (payload.bbox && payload.bbox.length === 4) {
    safeFitBounds(map, payload.bbox, 64);
    return { ok: true };
  }

  const center: [number, number] | undefined =
    payload.center && payload.center.length === 2
      ? payload.center
      : typeof payload.lng === 'number' && typeof payload.lat === 'number'
      ? [payload.lng, payload.lat]
      : undefined;

  const options: maplibregl.FlyToOptions = {
    duration: typeof payload.duration === 'number' ? payload.duration : 1000,
  };
  if (center) options.center = center;
  if (typeof payload.zoom === 'number') options.zoom = payload.zoom;
  if (typeof payload.bearing === 'number') options.bearing = payload.bearing;
  if (typeof payload.pitch === 'number') options.pitch = payload.pitch;

  map.flyTo(options);
  return { ok: true };
}

/** 处理 RENDER_MARKERS：在地图上落点标注 POI / 地理编码结果并自动 fitBounds */
function handleRenderMarkers(
  map: maplibregl.Map,
  payload: RenderMarkersPayload
): MapActionExecResult {
  let fc: FeatureCollection;
  if (payload.geojson) {
    fc = normalizeToFeatureCollection(payload.geojson);
  } else if (Array.isArray(payload.markers)) {
    fc = {
      type: 'FeatureCollection',
      features: payload.markers
        .filter((m) => Number.isFinite(m.lng) && Number.isFinite(m.lat))
        .map((m) => ({
          type: 'Feature',
          properties: { ...m },
          geometry: {
            type: 'Point',
            coordinates: [m.lng, m.lat],
          },
        })),
    };
  } else {
    return { ok: false, message: '未包含有效 POI 点位数据' };
  }

  const existingSource = map.getSource(MAP_SOURCES.AI_POI) as maplibregl.GeoJSONSource | undefined;
  let finalFc: FeatureCollection = fc;
  if (existingSource) {
    if (payload.append && payload.replace !== true) {
      // 同轮多步检索（如周边地铁 + 咖啡馆 + 商超）按 ID 或名称+坐标去重叠加，避免后批覆盖前批
      const prevData = (existingSource as unknown as { _data?: GeoJSON })._data;
      const prevFc = normalizeToFeatureCollection(prevData);
      const seen = new Set<string>();
      const mergedFeatures: Feature[] = [];
      for (const feat of [...prevFc.features, ...fc.features]) {
        const props = (feat.properties || {}) as Record<string, unknown>;
        const coordsKey =
          feat.geometry.type === 'Point'
            ? (feat.geometry.coordinates as number[]).slice(0, 2).join(',')
            : '';
        const dedupeKey = props.id
          ? `id:${String(props.id)}`
          : `pt:${String(props.name || '')}@${coordsKey}`;
        if (!seen.has(dedupeKey)) {
          seen.add(dedupeKey);
          mergedFeatures.push(feat);
        }
      }
      finalFc = { type: 'FeatureCollection', features: mergedFeatures };
    }
    existingSource.setData(finalFc);
  } else {
    map.addSource(MAP_SOURCES.AI_POI, {
      type: 'geojson',
      data: finalFc,
    });
  }

  if (!map.getLayer(MAP_LAYERS.AI_POI_CIRCLE)) {
    map.addLayer({
      id: MAP_LAYERS.AI_POI_CIRCLE,
      type: 'circle',
      source: MAP_SOURCES.AI_POI,
      paint: {
        'circle-radius': 8,
        'circle-color': '#2563EB',
        'circle-stroke-width': 2.5,
        'circle-stroke-color': '#FFFFFF',
        'circle-opacity': 0.95,
      },
    });
  }

  if (hasStyleGlyphs(map) && !map.getLayer(MAP_LAYERS.AI_POI_LABEL)) {
    map.addLayer({
      id: MAP_LAYERS.AI_POI_LABEL,
      type: 'symbol',
      source: MAP_SOURCES.AI_POI,
      layout: {
        'text-field': ['coalesce', ['get', 'name'], ''],
        'text-size': 12,
        'text-offset': [0, 1.35],
        'text-anchor': 'top',
        'text-max-width': 12,
        'text-optional': true,
      },
      paint: {
        'text-color': '#0F172A',
        'text-halo-color': '#FFFFFF',
        'text-halo-width': 1.5,
      },
    });
  }

  safeFitBounds(map, payload.append ? finalFc : payload.bbox || finalFc, 72);

  // 仅返回单个 POI 或地理编码结果时，自动弹出详情 Popup 提升交互直觉
  if (finalFc.features.length === 1 && finalFc.features[0].geometry.type === 'Point') {
    const feat = finalFc.features[0];
    const coords = (feat.geometry as Point).coordinates as [number, number];
    const popup = new maplibregl.Popup({ offset: 14, maxWidth: '300px' })
      .setLngLat(coords)
      .setHTML(buildPoiPopupHtml((feat.properties || {}) as PoiFeatureProps, coords))
      .addTo(map);
    mapRegistry.setActivePopup(popup);
  }

  return {
    ok: true,
    overlayStats: { poiCount: finalFc.features.length },
  };
}

/** 提取路径起终点要素：优先使用显式 origin/destination，否则自动取折线首尾顶点 */
function extractRouteEndpoints(
  fc: FeatureCollection,
  payload: RenderRoutePayload
): FeatureCollection<Point> {
  const points: Feature<Point>[] = [];

  if (payload.origin?.coordinates) {
    points.push({
      type: 'Feature',
      properties: {
        role: 'origin',
        label: payload.origin.name || '起点',
        name: payload.origin.name || '起点',
        mode: payload.mode || 'driving',
      },
      geometry: { type: 'Point', coordinates: payload.origin.coordinates },
    });
  }

  if (payload.destination?.coordinates) {
    points.push({
      type: 'Feature',
      properties: {
        role: 'destination',
        label: payload.destination.name || '终点',
        name: payload.destination.name || '终点',
        mode: payload.mode || 'driving',
      },
      geometry: { type: 'Point', coordinates: payload.destination.coordinates },
    });
  }

  if (points.length === 0) {
    // 若 GeoJSON 已含 Point 要素则直接使用，否则从首尾 LineString 顶点推导起终点
    const explicitPoints = fc.features.filter(
      (f): f is Feature<Point> => f.geometry.type === 'Point'
    );
    if (explicitPoints.length > 0) {
      return { type: 'FeatureCollection', features: explicitPoints };
    }

    const lineFeatures = fc.features.filter(
      (f): f is Feature<LineString | MultiLineString> =>
        f.geometry.type === 'LineString' || f.geometry.type === 'MultiLineString'
    );
    if (lineFeatures.length > 0) {
      const firstLine = lineFeatures[0].geometry;
      const lastLine = lineFeatures[lineFeatures.length - 1].geometry;
      const startCoord =
        firstLine.type === 'LineString' ? firstLine.coordinates[0] : firstLine.coordinates[0]?.[0];
      const lastSeg =
        lastLine.type === 'LineString'
          ? lastLine.coordinates
          : lastLine.coordinates[lastLine.coordinates.length - 1];
      const endCoord = lastSeg?.[lastSeg.length - 1];

      if (startCoord) {
        points.push({
          type: 'Feature',
          properties: { role: 'origin', label: '起', name: '路线起点', mode: payload.mode || 'driving' },
          geometry: { type: 'Point', coordinates: startCoord },
        });
      }
      if (endCoord) {
        points.push({
          type: 'Feature',
          properties: { role: 'destination', label: '终', name: '路线终点', mode: payload.mode || 'driving' },
          geometry: { type: 'Point', coordinates: endCoord },
        });
      }
    }
  }

  return { type: 'FeatureCollection', features: points };
}

/** 处理 RENDER_ROUTE：按出行方式渲染彩色路径描边、主线及起终点，并自动居中缩放 */
function handleRenderRoute(
  map: maplibregl.Map,
  payload: RenderRoutePayload
): MapActionExecResult {
  const fc = normalizeToFeatureCollection(payload.geojson);
  if (fc.features.length === 0) {
    return { ok: false, message: '未包含有效路径几何数据' };
  }

  const mode: RouteMode =
    payload.mode && payload.mode in ROUTE_MODE_STYLES ? payload.mode : 'driving';
  const styleSpec = ROUTE_MODE_STYLES[mode];

  const lineFeatures = fc.features
    .filter((f) => f.geometry.type === 'LineString' || f.geometry.type === 'MultiLineString')
    .map((f) => ({
      ...f,
      properties: {
        mode,
        distanceMeters: payload.distanceMeters,
        durationSeconds: payload.durationSeconds,
        instruction: payload.summary,
        ...(f.properties || {}),
      },
    }));

  const routeFc: FeatureCollection = {
    type: 'FeatureCollection',
    features: lineFeatures.length > 0 ? lineFeatures : fc.features,
  };
  const endpointFc = extractRouteEndpoints(fc, payload);

  const routeSource = map.getSource(MAP_SOURCES.AI_ROUTE) as maplibregl.GeoJSONSource | undefined;
  if (routeSource) {
    routeSource.setData(routeFc);
  } else {
    map.addSource(MAP_SOURCES.AI_ROUTE, { type: 'geojson', data: routeFc });
  }

  const ptSource = map.getSource(MAP_SOURCES.AI_ROUTE_POINTS) as maplibregl.GeoJSONSource | undefined;
  if (ptSource) {
    ptSource.setData(endpointFc);
  } else {
    map.addSource(MAP_SOURCES.AI_ROUTE_POINTS, { type: 'geojson', data: endpointFc });
  }

  // 每次切换出行模式时重建路线图层，确保虚线（line-dasharray）与配色干净切换不残留
  removeLayerSafe(map, MAP_LAYERS.AI_ROUTE_POINTS_LABEL);
  removeLayerSafe(map, MAP_LAYERS.AI_ROUTE_POINTS_CIRCLE);
  removeLayerSafe(map, MAP_LAYERS.AI_ROUTE_LINE);
  removeLayerSafe(map, MAP_LAYERS.AI_ROUTE_CASING);

  map.addLayer({
    id: MAP_LAYERS.AI_ROUTE_CASING,
    type: 'line',
    source: MAP_SOURCES.AI_ROUTE,
    layout: {
      'line-cap': 'round',
      'line-join': 'round',
    },
    paint: {
      'line-color': styleSpec.casing,
      'line-width': 9,
      'line-opacity': 0.9,
    },
  });

  const linePaint: Record<string, unknown> = {
    'line-color': styleSpec.color,
    'line-width': 5,
    'line-opacity': 0.95,
  };
  if (styleSpec.dasharray) {
    linePaint['line-dasharray'] = styleSpec.dasharray;
  }

  map.addLayer({
    id: MAP_LAYERS.AI_ROUTE_LINE,
    type: 'line',
    source: MAP_SOURCES.AI_ROUTE,
    layout: {
      'line-cap': 'round',
      'line-join': 'round',
    },
    paint: linePaint as maplibregl.LineLayerSpecification['paint'],
  });

  map.addLayer({
    id: MAP_LAYERS.AI_ROUTE_POINTS_CIRCLE,
    type: 'circle',
    source: MAP_SOURCES.AI_ROUTE_POINTS,
    paint: {
      'circle-radius': 9,
      'circle-color': [
        'match',
        ['get', 'role'],
        'origin',
        '#10B981',
        'destination',
        '#EF4444',
        styleSpec.color,
      ],
      'circle-stroke-width': 2.5,
      'circle-stroke-color': '#FFFFFF',
    },
  });

  if (hasStyleGlyphs(map)) {
    map.addLayer({
      id: MAP_LAYERS.AI_ROUTE_POINTS_LABEL,
      type: 'symbol',
      source: MAP_SOURCES.AI_ROUTE_POINTS,
      layout: {
        'text-field': ['coalesce', ['get', 'label'], ''],
        'text-size': 11,
        'text-offset': [0, 1.5],
        'text-anchor': 'top',
        'text-optional': true,
      },
      paint: {
        'text-color': '#0F172A',
        'text-halo-color': '#FFFFFF',
        'text-halo-width': 1.5,
      },
    });
  }

  safeFitBounds(map, payload.bbox || routeFc, 72);

  return {
    ok: true,
    overlayStats: { routeCount: routeFc.features.length },
  };
}

/** 处理 UPDATE_LAYER_STYLE：校验目标图层（支持精确与模糊匹配）并动态更新样式与显隐 */
function handleUpdateLayerStyle(
  map: maplibregl.Map,
  payload: UpdateLayerStylePayload
): MapActionExecResult {
  const requestedId = payload.layerId || payload.layer || payload.layerName;
  if (!requestedId) {
    return { ok: false, message: '未指定要修改的图层 ID' };
  }

  const style = map.getStyle();
  const layers = style?.layers || [];
  let matchedLayers = layers.filter((l) => l.id === requestedId);

  // 精确 ID 未命中时降级为不区分大小写的包含匹配，适配不同矢量底图的图层命名差异
  if (matchedLayers.length === 0) {
    const lower = requestedId.toLowerCase();
    matchedLayers = layers.filter((l) => l.id.toLowerCase().includes(lower));
  }

  if (matchedLayers.length === 0) {
    return { ok: false, message: `当前底图中未找到图层 "${requestedId}"` };
  }

  let updatedCount = 0;
  for (const layer of matchedLayers) {
    const paintUpdates: Record<string, unknown> = { ...(payload.paint || {}) };
    if (payload.property && payload.value !== undefined) {
      paintUpdates[payload.property] = payload.value;
    }
    if (payload.color) {
      if (layer.type === 'fill') paintUpdates['fill-color'] = payload.color;
      else if (layer.type === 'line') paintUpdates['line-color'] = payload.color;
      else if (layer.type === 'circle') paintUpdates['circle-color'] = payload.color;
      else if (layer.type === 'background') paintUpdates['background-color'] = payload.color;
      else if (layer.type === 'symbol') paintUpdates['text-color'] = payload.color;
    }
    if (typeof payload.opacity === 'number') {
      if (layer.type === 'fill') paintUpdates['fill-opacity'] = payload.opacity;
      else if (layer.type === 'line') paintUpdates['line-opacity'] = payload.opacity;
      else if (layer.type === 'circle') paintUpdates['circle-opacity'] = payload.opacity;
      else if (layer.type === 'raster') paintUpdates['raster-opacity'] = payload.opacity;
    }
    if (typeof payload.lineWidth === 'number' && layer.type === 'line') {
      paintUpdates['line-width'] = payload.lineWidth;
    }

    for (const [prop, val] of Object.entries(paintUpdates)) {
      try {
        map.setPaintProperty(layer.id, prop, val);
        updatedCount += 1;
      } catch {
        // 忽略当前图层类型不支持的 paint 属性
      }
    }

    const layoutUpdates: Record<string, unknown> = { ...(payload.layout || {}) };
    if (typeof payload.visible === 'boolean') {
      layoutUpdates.visibility = payload.visible ? 'visible' : 'none';
    }
    for (const [prop, val] of Object.entries(layoutUpdates)) {
      try {
        map.setLayoutProperty(layer.id, prop, val);
        updatedCount += 1;
      } catch {
        // 忽略当前图层类型不支持的 layout 属性
      }
    }
  }

  return updatedCount > 0
    ? { ok: true, message: `已更新 ${matchedLayers.length} 个图层样式` }
    : { ok: false, message: `图层 "${requestedId}" 样式属性无法应用` };
}

/** 处理 RENDER_POLYGON：高亮渲染通用多边形 GeoJSON 区域并自动缩放定位 */
function handleRenderPolygon(
  map: maplibregl.Map,
  payload: RenderPolygonPayload
): MapActionExecResult {
  const fc = payload.geojson ? normalizeToFeatureCollection(payload.geojson) : null;

  if (!fc || fc.features.length === 0) {
    return { ok: false, message: '未包含有效的多边形数据' };
  }

  const enrichedFc: FeatureCollection = {
    type: 'FeatureCollection',
    features: fc.features.map((f) => ({
      ...f,
      properties: {
        name: payload.name,
        description: payload.description,
        ...(f.properties || {}),
      },
    })),
  };

  const source = map.getSource(MAP_SOURCES.AI_POLYGON) as maplibregl.GeoJSONSource | undefined;
  if (source) {
    source.setData(enrichedFc);
  } else {
    map.addSource(MAP_SOURCES.AI_POLYGON, { type: 'geojson', data: enrichedFc });
  }

  if (!map.getLayer(MAP_LAYERS.AI_POLYGON_FILL)) {
    map.addLayer({
      id: MAP_LAYERS.AI_POLYGON_FILL,
      type: 'fill',
      source: MAP_SOURCES.AI_POLYGON,
      paint: {
        'fill-color': '#2563EB',
        'fill-opacity': 0.22,
      },
    });
  }

  if (!map.getLayer(MAP_LAYERS.AI_POLYGON_OUTLINE)) {
    map.addLayer({
      id: MAP_LAYERS.AI_POLYGON_OUTLINE,
      type: 'line',
      source: MAP_SOURCES.AI_POLYGON,
      paint: {
        'line-color': '#1D4ED8',
        'line-width': 2.5,
      },
    });
  }

  if (hasStyleGlyphs(map) && !map.getLayer(MAP_LAYERS.AI_POLYGON_LABEL)) {
    map.addLayer({
      id: MAP_LAYERS.AI_POLYGON_LABEL,
      type: 'symbol',
      source: MAP_SOURCES.AI_POLYGON,
      layout: {
        'text-field': ['coalesce', ['get', 'name'], '目标区域'],
        'text-size': 13,
        'text-optional': true,
      },
      paint: {
        'text-color': '#1E3A8A',
        'text-halo-color': '#FFFFFF',
        'text-halo-width': 1.8,
      },
    });
  }

  safeFitBounds(map, payload.bbox || enrichedFc, 80);

  return {
    ok: true,
    overlayStats: { polygonCount: enrichedFc.features.length },
  };
}

/** 通用 GeoJSON 产物兜底渲染器（按面/线/点自动分层展示） */
function renderGenericArtifactGeojson(
  map: maplibregl.Map,
  geojson: GeoJSON,
  bbox?: [number, number, number, number]
): MapActionExecResult {
  const fc = normalizeToFeatureCollection(geojson);
  const source = map.getSource(MAP_SOURCES.AI_ARTIFACT) as maplibregl.GeoJSONSource | undefined;
  if (source) {
    source.setData(fc);
  } else {
    map.addSource(MAP_SOURCES.AI_ARTIFACT, { type: 'geojson', data: fc });
  }

  if (!map.getLayer(MAP_LAYERS.AI_ARTIFACT_FILL)) {
    map.addLayer({
      id: MAP_LAYERS.AI_ARTIFACT_FILL,
      type: 'fill',
      source: MAP_SOURCES.AI_ARTIFACT,
      filter: ['==', ['geometry-type'], 'Polygon'],
      paint: {
        'fill-color': '#0EA5E9',
        'fill-opacity': 0.2,
      },
    });
  }

  if (!map.getLayer(MAP_LAYERS.AI_ARTIFACT_LINE)) {
    map.addLayer({
      id: MAP_LAYERS.AI_ARTIFACT_LINE,
      type: 'line',
      source: MAP_SOURCES.AI_ARTIFACT,
      filter: ['in', ['geometry-type'], ['literal', ['LineString', 'Polygon']]],
      paint: {
        'line-color': '#0284C7',
        'line-width': 3,
      },
    });
  }

  if (!map.getLayer(MAP_LAYERS.AI_ARTIFACT_POINT)) {
    map.addLayer({
      id: MAP_LAYERS.AI_ARTIFACT_POINT,
      type: 'circle',
      source: MAP_SOURCES.AI_ARTIFACT,
      filter: ['==', ['geometry-type'], 'Point'],
      paint: {
        'circle-radius': 7,
        'circle-color': '#0284C7',
        'circle-stroke-width': 2,
        'circle-stroke-color': '#FFFFFF',
      },
    });
  }

  safeFitBounds(map, bbox || fc, 72);
  return {
    ok: true,
    overlayStats: { artifactCount: fc.features.length },
  };
}

/** 处理 LOAD_ARTIFACT：异步拉取 Redis 暂存的大体积 GeoJSON 并按 targetAction/renderType 分发渲染 */
async function handleLoadArtifact(
  map: maplibregl.Map,
  payload: LoadArtifactPayload
): Promise<MapActionExecResult> {
  if (!payload.artifactId) {
    return { ok: false, message: '缺少 artifactId 参数' };
  }

  try {
    const artifact = await getArtifact(payload.artifactId);
    const geojson = (artifact.geojson ||
      (artifact.data && typeof artifact.data === 'object' && 'type' in artifact.data
        ? artifact.data
        : artifact)) as GeoJSON;

    if (!geojson || !('type' in geojson)) {
      return { ok: false, message: '拉取的 Artifact 不包含有效 GeoJSON' };
    }

    const targetAction = payload.targetAction;
    const artifactMode =
      (typeof artifact.mode === 'string' ? (artifact.mode as RouteMode) : undefined) ||
      payload.mode;

    if (targetAction === 'RENDER_MARKERS' || payload.renderType === 'markers') {
      return handleRenderMarkers(map, {
        geojson: normalizeToFeatureCollection(geojson),
        bbox: payload.bbox || artifact.bbox,
      });
    }
    if (targetAction === 'RENDER_ROUTE' || payload.renderType === 'route') {
      return handleRenderRoute(map, {
        mode: artifactMode || 'driving',
        geojson: normalizeToFeatureCollection(geojson),
        bbox: payload.bbox || artifact.bbox,
      });
    }
    if (targetAction === 'RENDER_POLYGON' || payload.renderType === 'polygon') {
      return handleRenderPolygon(map, {
        geojson,
        bbox: payload.bbox || artifact.bbox,
      });
    }
    return renderGenericArtifactGeojson(map, geojson, payload.bbox || artifact.bbox);
  } catch (err) {
    const message = err instanceof Error ? err.message : '加载地图大数据产物失败';
    return { ok: false, message };
  }
}

/** 清空所有 AI 叠加图层、数据源及当前弹窗与重放记录 */
export function clearAiMapOverlays(map: maplibregl.Map | null): void {
  mapRegistry.clearActivePopup();
  mapRegistry.clearOverlayActions();
  if (!map) return;

  for (const layerId of [...AI_OVERLAY_LAYER_IDS].reverse()) {
    removeLayerSafe(map, layerId);
  }
  for (const sourceId of AI_OVERLAY_SOURCE_IDS) {
    removeSourceSafe(map, sourceId);
  }
}

/**
 * 地图动作统一执行入口：将后端 SSE 下发的 map_action 翻译为真实 MapLibre GL v5 操作。
 * 若底图样式尚未加载完成，会短时等待 idle 事件后再安全挂载图层。
 */
export async function executeMapAction(
  map: maplibregl.Map | null,
  event: MapActionEventData,
  options?: { record?: boolean }
): Promise<MapActionExecResult> {
  if (!map) {
    return { ok: false, message: '地图实例尚未就绪' };
  }

  // 若刚完成地图初始化或底图切换，等待样式就绪后再叠加图层，避免 style not done loading 错误
  if (!map.isStyleLoaded()) {
    await new Promise<void>((resolve) => {
      map.once('idle', () => resolve());
      setTimeout(resolve, 600);
    });
  }

  ensureInteractiveHandlers(map);

  if (options?.record !== false) {
    mapRegistry.recordOverlayAction(event);
  }

  switch (event.action) {
    case 'FLY_TO':
    case 'SET_VIEW':
      return handleFlyTo(map, getActionPayload<FlyToPayload>(event));
    case 'RENDER_MARKERS':
      return handleRenderMarkers(map, getActionPayload<RenderMarkersPayload>(event));
    case 'RENDER_ROUTE':
      return handleRenderRoute(map, getActionPayload<RenderRoutePayload>(event));
    case 'UPDATE_LAYER_STYLE':
      return handleUpdateLayerStyle(map, getActionPayload<UpdateLayerStylePayload>(event));
    case 'RENDER_POLYGON':
      return handleRenderPolygon(map, getActionPayload<RenderPolygonPayload>(event));
    case 'LOAD_ARTIFACT':
      return handleLoadArtifact(map, getActionPayload<LoadArtifactPayload>(event));
    case 'CLEAR_OVERLAYS':
    case 'CLEAR_LAYERS':
      clearAiMapOverlays(map);
      return {
        ok: true,
        overlayStats: { poiCount: 0, routeCount: 0, polygonCount: 0, artifactCount: 0 },
      };
    default:
      return { ok: false, message: `未支持的地图动作: ${String(event.action)}` };
  }
}

/** 按顺序批量重放历史或缓存的地图指令（用于切换会话、历史消息“在地图上重放”及切换底图恢复） */
export async function replayMapActions(
  map: maplibregl.Map | null,
  actions: MapActionEventData[],
  options?: { clearFirst?: boolean; record?: boolean }
): Promise<MapOverlayStats> {
  const stats: MapOverlayStats = { poiCount: 0, routeCount: 0, polygonCount: 0, artifactCount: 0 };
  if (!map || !actions.length) return stats;

  if (options?.clearFirst) {
    clearAiMapOverlays(map);
  }

  for (const action of actions) {
    const res = await executeMapAction(map, action, { record: options?.record ?? true });
    if (res.overlayStats) {
      Object.assign(stats, res.overlayStats);
    }
  }
  return stats;
}
