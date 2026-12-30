// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { useCallback, useEffect, useRef } from 'react';
import maplibregl from 'maplibre-gl';
import {
  DARK_THEME_BASEMAP_ID,
  DEFAULT_BASEMAP_ID,
  DEFAULT_MAP_CENTER,
  DEFAULT_MAP_ZOOM,
  getBasemapById,
} from '@/config/mapConfig';
import { useAppDispatch, useAppSelector } from '@/store';
import {
  mergeOverlayStats,
  resetOverlayStats,
  setBasemapId,
  setMapReady,
  setViewState,
} from '@/store/slices/mapSlice';
import { useThemeMode } from '@/theme/ThemeContext';
import { mapRegistry } from '@/utils/mapRegistry';
import { clearAiMapOverlays, replayMapActions } from '@/utils/mapActionExecutor';

/**
 * 管理 MapLibre GL v5 地图实例生命周期、分栏拖拽自适应 resize、
 * 视口遥测同步、浅/深主题联动暗色底图以及“底图切换 + AI 叠加层自动重放”。
 */
export function useMapInstance(containerRef: React.RefObject<HTMLDivElement | null>) {
  const dispatch = useAppDispatch();
  const { themeMode } = useThemeMode();
  const basemapId = useAppSelector((s) => s.map.basemapId);

  /** 记录进入深色模式前的浅色底图 ID，切回浅色时自动还原 */
  const lastLightBasemapRef = useRef<string>(
    basemapId !== DARK_THEME_BASEMAP_ID ? basemapId : DEFAULT_BASEMAP_ID
  );
  /** 仅用于初始化时锁定首屏底图，避免 basemapId 变化触发整张地图销毁重建 */
  const initialBasemapRef = useRef<string>(
    themeMode === 'dark' ? DARK_THEME_BASEMAP_ID : basemapId
  );
  const prevThemeRef = useRef(themeMode);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    const initialId = initialBasemapRef.current;
    const initialBasemap = getBasemapById(initialId);
    if (initialId !== basemapId) {
      dispatch(setBasemapId(initialId));
    }

    const map = new maplibregl.Map({
      container,
      style: initialBasemap.style,
      center: DEFAULT_MAP_CENTER,
      zoom: DEFAULT_MAP_ZOOM,
      bearing: 0,
      pitch: 0,
      attributionControl: { compact: true },
    });

    map.addControl(
      new maplibregl.NavigationControl({ visualizePitch: true, showCompass: true }),
      'bottom-right'
    );
    map.addControl(new maplibregl.ScaleControl({ maxWidth: 110, unit: 'metric' }), 'bottom-left');

    mapRegistry.setMap(map);

    /** 将 MapLibre 当前视口同步为可序列化的 Redux 遥测数据 */
    const syncViewState = () => {
      const c = map.getCenter();
      dispatch(
        setViewState({
          lng: Number(c.lng.toFixed(6)),
          lat: Number(c.lat.toFixed(6)),
          zoom: Number(map.getZoom().toFixed(2)),
          bearing: Number(map.getBearing().toFixed(1)),
          pitch: Number(map.getPitch().toFixed(1)),
        })
      );
    };

    map.on('load', () => {
      dispatch(setMapReady(true));
      syncViewState();
    });

    map.on('moveend', syncViewState);

    // 监听容器尺寸变化（如拖拽右侧分栏或折叠会话栏），经 rAF 合并后平滑调用 map.resize()
    let resizeRaf: number | null = null;
    const resizeObserver = new ResizeObserver(() => {
      if (resizeRaf !== null) cancelAnimationFrame(resizeRaf);
      resizeRaf = requestAnimationFrame(() => {
        try {
          map.resize();
        } catch {
          // 忽略卸载过程中的 resize 异常
        }
      });
    });
    resizeObserver.observe(container);

    return () => {
      if (resizeRaf !== null) cancelAnimationFrame(resizeRaf);
      resizeObserver.disconnect();
      mapRegistry.clearActivePopup();
      mapRegistry.setMap(null);
      dispatch(setMapReady(false));
      map.remove();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [containerRef, dispatch]);

  /** 切换底图样式，并在新样式加载完成后自动重放已叠加的 AI 图层 */
  const switchBasemap = useCallback(
    (nextBasemapId: string) => {
      const map = mapRegistry.getMap();
      if (!map || nextBasemapId === basemapId) return;

      if (nextBasemapId !== DARK_THEME_BASEMAP_ID) {
        lastLightBasemapRef.current = nextBasemapId;
      }

      const target = getBasemapById(nextBasemapId);
      // 切换底图时保留点/线/面等业务覆盖物，但跳过针对旧底图调色的 UPDATE_LAYER_STYLE，避免浅色定制样式污染暗夜底图
      const savedOverlays = mapRegistry
        .getOverlayActions()
        .filter((action) => action.type !== 'UPDATE_LAYER_STYLE');
      dispatch(setBasemapId(nextBasemapId));

      map.setStyle(target.style);
      map.once('style.load', () => {
        if (savedOverlays.length > 0) {
          void replayMapActions(map, savedOverlays, { clearFirst: false, record: false }).then(
            (stats) => {
              dispatch(mergeOverlayStats(stats));
            }
          );
        }
      });
    },
    [basemapId, dispatch]
  );

  // 浅/深主题切换时自动联动暗夜底图与浅色底图
  useEffect(() => {
    if (prevThemeRef.current === themeMode) return;
    prevThemeRef.current = themeMode;

    if (themeMode === 'dark') {
      if (basemapId !== DARK_THEME_BASEMAP_ID) {
        lastLightBasemapRef.current = basemapId;
        switchBasemap(DARK_THEME_BASEMAP_ID);
      }
    } else if (basemapId === DARK_THEME_BASEMAP_ID) {
      switchBasemap(lastLightBasemapRef.current || DEFAULT_BASEMAP_ID);
    }
  }, [basemapId, switchBasemap, themeMode]);

  /** 飞跃复位至默认中心点（上海东方明珠塔）与缩放层级 */
  const resetToDefaultView = useCallback(() => {
    const map = mapRegistry.getMap();
    if (!map) return;
    map.flyTo({
      center: DEFAULT_MAP_CENTER,
      zoom: DEFAULT_MAP_ZOOM,
      bearing: 0,
      pitch: 0,
      duration: 900,
    });
  }, []);

  /** 一键清空地图上全部 AI 叠加图层并重置计数 */
  const clearOverlays = useCallback(() => {
    clearAiMapOverlays(mapRegistry.getMap());
    dispatch(resetOverlayStats());
  }, [dispatch]);

  return {
    switchBasemap,
    resetToDefaultView,
    clearOverlays,
  };
}
