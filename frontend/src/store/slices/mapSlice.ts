// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { createSlice, type PayloadAction } from '@reduxjs/toolkit';
import { DEFAULT_BASEMAP_ID, DEFAULT_MAP_CENTER, DEFAULT_MAP_ZOOM } from '@/config/mapConfig';
import type { MapOverlayStats, MapViewState } from '@/types/map';

/** 地图可序列化 UI 状态切片（地图引擎本体存放于 mapRegistry，严禁放进此处） */
interface MapState {
  /** MapLibre 底图是否已完成初次加载 */
  mapReady: boolean;
  /** 当前选中的底图源 ID */
  basemapId: string;
  /** 当前地图视口遥测快照（经纬度、缩放、方位角、倾角） */
  viewState: MapViewState;
  /** 当前地图叠加的 AI 要素数量统计 */
  overlayStats: MapOverlayStats;
}

const initialState: MapState = {
  mapReady: false,
  basemapId: DEFAULT_BASEMAP_ID,
  viewState: {
    lng: DEFAULT_MAP_CENTER[0],
    lat: DEFAULT_MAP_CENTER[1],
    zoom: DEFAULT_MAP_ZOOM,
    bearing: 0,
    pitch: 0,
  },
  overlayStats: {
    poiCount: 0,
    routeCount: 0,
    polygonCount: 0,
    artifactCount: 0,
  },
};

const mapSlice = createSlice({
  name: 'map',
  initialState,
  reducers: {
    setMapReady(state, action: PayloadAction<boolean>) {
      state.mapReady = action.payload;
    },
    setBasemapId(state, action: PayloadAction<string>) {
      state.basemapId = action.payload;
    },
    setViewState(state, action: PayloadAction<MapViewState>) {
      state.viewState = action.payload;
    },
    mergeOverlayStats(state, action: PayloadAction<Partial<MapOverlayStats>>) {
      state.overlayStats = { ...state.overlayStats, ...action.payload };
    },
    resetOverlayStats(state) {
      state.overlayStats = { poiCount: 0, routeCount: 0, polygonCount: 0, artifactCount: 0 };
    },
  },
});

export const {
  setMapReady,
  setBasemapId,
  setViewState,
  mergeOverlayStats,
  resetOverlayStats,
} = mapSlice.actions;

export default mapSlice.reducer;
