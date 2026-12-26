// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type maplibregl from 'maplibre-gl';
import type { MapActionEventData } from '@/types/sse';

/**
 * 全局地图实例注册中心（脱离 Redux 单独托管）。
 * MapLibre 实例不可序列化，严禁存入 Redux State，
 * 避免触发 Immer Proxy 劫持与 WebGL 上下文内存泄漏。
 */
class MapRegistry {
  /** 当前活跃的 MapLibre GL v5 地图实例 */
  private map: maplibregl.Map | null = null;
  /** 当前打开的地图 Popup 弹窗实例（保证单次仅展示一个弹窗） */
  private activePopup: maplibregl.Popup | null = null;
  /** 最近叠加的地图指令缓存（用于底图切换后无缝重放 AI 覆盖物） */
  private recentOverlayActions: MapActionEventData[] = [];

  setMap(map: maplibregl.Map | null) {
    this.map = map;
  }

  getMap(): maplibregl.Map | null {
    return this.map;
  }

  setActivePopup(popup: maplibregl.Popup | null) {
    if (this.activePopup) {
      this.activePopup.remove();
    }
    this.activePopup = popup;
  }

  clearActivePopup() {
    if (this.activePopup) {
      this.activePopup.remove();
      this.activePopup = null;
    }
  }

  /** 记录叠加类地图动作（上限 30 条），供底图切换后自动恢复渲染 */
  recordOverlayAction(action: MapActionEventData) {
    if (action.action === 'CLEAR_OVERLAYS' || action.action === 'CLEAR_LAYERS') {
      this.recentOverlayActions = [];
      return;
    }
    if (action.action === 'FLY_TO' || action.action === 'SET_VIEW') {
      return;
    }
    // 仅保留最近 30 条叠加指令，避免长时间会话导致重放列表无限增长
    this.recentOverlayActions.push(action);
    if (this.recentOverlayActions.length > 30) {
      this.recentOverlayActions = this.recentOverlayActions.slice(-30);
    }
  }

  getOverlayActions(): MapActionEventData[] {
    return [...this.recentOverlayActions];
  }

  clearOverlayActions() {
    this.recentOverlayActions = [];
  }
}

export const mapRegistry = new MapRegistry();
