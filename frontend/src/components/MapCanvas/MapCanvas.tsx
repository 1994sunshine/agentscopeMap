// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useRef, useState } from 'react';
import { Popover, Tooltip } from 'antd';
import {
  AimOutlined,
  CheckOutlined,
  DeleteOutlined,
  GlobalOutlined,
} from '@ant-design/icons';
import { BASEMAP_OPTIONS, getBasemapById } from '@/config/mapConfig';
import { useAppSelector } from '@/store';
import { useMapInstance } from '@/hooks/useMapInstance';

/**
 * 中央 MapLibre GL v5 地图画布组件（磨砂玻璃 HUD 风格）：
 * 集成半透明底图切换器、复位默认视图（上海东方明珠塔）、清空 AI 图层以及左下角极简经纬度/缩放遥测条。
 */
const MapCanvas: React.FC = () => {
  const containerRef = useRef<HTMLDivElement | null>(null);
  /** 控制右上角底图切换 Popover 展开状态 */
  const [basemapPopoverOpen, setBasemapPopoverOpen] = useState(false);

  const basemapId = useAppSelector((s) => s.map.basemapId);
  const viewState = useAppSelector((s) => s.map.viewState);
  const overlayStats = useAppSelector((s) => s.map.overlayStats);

  const { switchBasemap, resetToDefaultView, clearOverlays } = useMapInstance(containerRef);

  const currentBasemap = getBasemapById(basemapId);
  const totalOverlays =
    overlayStats.poiCount +
    overlayStats.routeCount +
    overlayStats.polygonCount +
    overlayStats.artifactCount;

  const basemapContent = (
    <div className="asm-basemap-list">
      {BASEMAP_OPTIONS.map((item) => {
        const active = item.id === basemapId;
        return (
          <button
            key={item.id}
            type="button"
            className={`asm-basemap-item ${active ? 'is-active' : ''}`}
            onClick={() => {
              switchBasemap(item.id);
              setBasemapPopoverOpen(false);
            }}
          >
            <div className="asm-basemap-item__head">
              <span className="asm-basemap-item__name">{item.name}</span>
              <span className="asm-basemap-item__right">
                <span className={`asm-basemap-item__tag ${active ? 'is-active' : ''}`}>
                  {item.tag}
                </span>
                {active && <CheckOutlined className="asm-basemap-item__check" />}
              </span>
            </div>
            <div className="asm-basemap-item__desc">{item.description}</div>
          </button>
        );
      })}
    </div>
  );

  return (
    <div className="asm-map-canvas">
      <div ref={containerRef} className="asm-map-canvas__viewport" />

      {/* 右上角毛玻璃悬浮 GIS 工具条（底图切换 / 复位 / 清空叠加层） */}
      <div className="asm-map-controls">
        <Popover
          content={basemapContent}
          title="切换底图数据源"
          trigger="click"
          placement="bottomRight"
          open={basemapPopoverOpen}
          onOpenChange={setBasemapPopoverOpen}
        >
          <button type="button" className="asm-map-glass-btn asm-map-glass-btn--label">
            <GlobalOutlined />
            <span>{currentBasemap.name}</span>
          </button>
        </Popover>

        <span className="asm-map-controls__divider" />

        <Tooltip title="复位至默认视图">
          <button
            type="button"
            className="asm-map-glass-btn"
            onClick={resetToDefaultView}
            aria-label="复位至默认视图"
          >
            <AimOutlined />
          </button>
        </Tooltip>

        <Tooltip title={totalOverlays > 0 ? `清空 ${totalOverlays} 个 AI 图层` : '暂无 AI 叠加图层'}>
          <button
            type="button"
            className="asm-map-glass-btn"
            disabled={totalOverlays === 0}
            onClick={clearOverlays}
            aria-label="清空地图叠加图层"
          >
            <DeleteOutlined />
            {totalOverlays > 0 && <span className="asm-map-glass-btn__count">{totalOverlays}</span>}
          </button>
        </Tooltip>
      </div>

      {/* 左下角毛玻璃经纬度、缩放层级与叠加层统计遥测 HUD */}
      <div className="asm-map-telemetry">
        <span>
          {viewState.lng.toFixed(4)}, {viewState.lat.toFixed(4)}
        </span>
        <span className="asm-map-telemetry__sep">|</span>
        <span>Z {viewState.zoom.toFixed(1)}</span>
        {viewState.pitch > 0 && (
          <>
            <span className="asm-map-telemetry__sep">|</span>
            <span>{Math.round(viewState.pitch)}°</span>
          </>
        )}
        {totalOverlays > 0 && (
          <>
            <span className="asm-map-telemetry__sep">|</span>
            <span className="asm-map-telemetry__badges">
              {overlayStats.poiCount > 0 && `POI ${overlayStats.poiCount}`}
              {overlayStats.routeCount > 0 && ` 路线 ${overlayStats.routeCount}`}
              {overlayStats.polygonCount > 0 && ` 区域 ${overlayStats.polygonCount}`}
            </span>
          </>
        )}
      </div>
    </div>
  );
};

export default MapCanvas;
