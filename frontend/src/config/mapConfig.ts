// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { StyleSpecification } from 'maplibre-gl';
import type { BasemapOption } from '@/types/map';

/** 解析环境变量中的数值，非法或未配置时回退默认值 */
const parseEnvNumber = (val: string | undefined, fallback: number): number => {
  if (!val) return fallback;
  const parsed = Number(val);
  return Number.isFinite(parsed) ? parsed : fallback;
};

/** 地图默认初始中心点（默认上海东方明珠塔 [经度, 纬度]，WGS84） */
export const DEFAULT_MAP_CENTER: [number, number] = [
  parseEnvNumber(import.meta.env.VITE_DEFAULT_MAP_LNG, 121.495316),
  parseEnvNumber(import.meta.env.VITE_DEFAULT_MAP_LAT, 31.24191),
];

/** 地图默认初始缩放级别 */
export const DEFAULT_MAP_ZOOM = parseEnvNumber(import.meta.env.VITE_DEFAULT_MAP_ZOOM, 12);

/** Carto DarkMatter 暗夜石墨底图样式（免 Key，适配 Codex 深色模式） */
const CARTO_DARK_MATTER_STYLE: StyleSpecification = {
  version: 8,
  name: 'Carto DarkMatter Raster',
  sources: {
    'carto-dark': {
      type: 'raster',
      tiles: [
        'https://a.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}@2x.png',
        'https://b.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}@2x.png',
        'https://c.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}@2x.png',
      ],
      tileSize: 256,
      attribution: '&copy; OpenStreetMap contributors &copy; CARTO',
    },
  },
  layers: [
    {
      id: 'carto-dark-layer',
      type: 'raster',
      source: 'carto-dark',
      minzoom: 0,
      maxzoom: 20,
    },
  ],
};

/** 暗色模式自动联动的默认暗夜底图 ID（OpenFreeMap 官方免 Key 暗色矢量底图） */
export const DARK_THEME_BASEMAP_ID = 'openfreemap-dark';

/** Carto Voyager 栅格街道底图样式（免 Key，弱网兜底） */
const CARTO_VOYAGER_STYLE: StyleSpecification = {
  version: 8,
  name: 'Carto Voyager Raster',
  sources: {
    'carto-voyager': {
      type: 'raster',
      tiles: [
        'https://a.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}@2x.png',
        'https://b.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}@2x.png',
        'https://c.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}@2x.png',
      ],
      tileSize: 256,
      attribution: '&copy; OpenStreetMap contributors &copy; CARTO',
    },
  },
  layers: [
    {
      id: 'carto-voyager-layer',
      type: 'raster',
      source: 'carto-voyager',
      minzoom: 0,
      maxzoom: 20,
    },
  ],
};

/** OpenStreetMap 标准栅格底图样式 */
const OSM_STANDARD_STYLE: StyleSpecification = {
  version: 8,
  name: 'OpenStreetMap Raster',
  sources: {
    'osm-raster': {
      type: 'raster',
      tiles: ['https://tile.openstreetmap.org/{z}/{x}/{y}.png'],
      tileSize: 256,
      attribution: '&copy; OpenStreetMap contributors',
    },
  },
  layers: [
    {
      id: 'osm-raster-layer',
      type: 'raster',
      source: 'osm-raster',
      minzoom: 0,
      maxzoom: 19,
    },
  ],
};

/** 根据天地图 Token 动态构建矢量/影像 WMTS 样式（含中文地名注记叠加层） */
const createTiandituStyle = (tk: string, layer: 'vec' | 'img'): StyleSpecification => {
  const isImg = layer === 'img';
  const baseLayer = isImg ? 'img_w' : 'vec_w';
  const labelLayer = isImg ? 'cia_w' : 'cva_w';
  return {
    version: 8,
    name: isImg ? '天地图影像' : '天地图矢量',
    sources: {
      'tdt-base': {
        type: 'raster',
        tiles: [0, 1, 2, 3].map(
          (i) =>
            `https://t${i}.tianditu.gov.cn/${baseLayer}/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=${layer}&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&tk=${tk}`
        ),
        tileSize: 256,
        attribution: '&copy; 天地图 GS(2024)0568号',
      },
      'tdt-label': {
        type: 'raster',
        tiles: [0, 1, 2, 3].map(
          (i) =>
            `https://t${i}.tianditu.gov.cn/${labelLayer}/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=${isImg ? 'cia' : 'cva'}&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&tk=${tk}`
        ),
        tileSize: 256,
      },
    },
    layers: [
      { id: 'tdt-base-layer', type: 'raster', source: 'tdt-base', minzoom: 0, maxzoom: 18 },
      { id: 'tdt-label-layer', type: 'raster', source: 'tdt-label', minzoom: 0, maxzoom: 18 },
    ],
  };
};

/**
 * 组装可选底图列表：默认内置 4 套免 Key 开源矢量/栅格底图；
 * 若配置了 VITE_TIANDITU_TK 或 VITE_CUSTOM_STYLE_URL，则自动置顶供优先使用。
 */
const buildBasemapOptions = (): BasemapOption[] => {
  const options: BasemapOption[] = [
    {
      id: 'openfreemap-liberty',
      name: 'OpenFreeMap 矢量',
      description: '免费开源矢量底图，支持图层样式动态调整',
      tag: '矢量',
      style: 'https://tiles.openfreemap.org/styles/liberty',
    },
    {
      id: 'openfreemap-bright',
      name: 'OpenFreeMap 简约白',
      description: '清新浅色矢量底图，突出规划地块与路径覆盖物',
      tag: '矢量',
      style: 'https://tiles.openfreemap.org/styles/bright',
    },
    {
      id: 'openfreemap-dark',
      name: 'OpenFreeMap 暗夜',
      description: '免 Key 开源暗色矢量底图，深色模式下突出路线与热点标注',
      tag: '暗色',
      style: 'https://tiles.openfreemap.org/styles/fiord',
    },
    {
      id: 'carto-dark-matter',
      name: 'Carto 暗夜石墨',
      description: '高对比暗色底图，深色模式下突出路线与热点标注',
      tag: '暗色',
      style: CARTO_DARK_MATTER_STYLE,
    },
    {
      id: 'carto-voyager',
      name: 'Carto Voyager',
      description: '高清栅格街道图，弱网环境快速加载兜底',
      tag: '栅格',
      style: CARTO_VOYAGER_STYLE,
    },
    {
      id: 'osm-standard',
      name: 'OSM 标准图',
      description: 'OpenStreetMap 全球开放街道栅格图',
      tag: '栅格',
      style: OSM_STANDARD_STYLE,
    },
  ];

  const tdtTk = import.meta.env.VITE_TIANDITU_TK?.trim();
  if (tdtTk) {
    options.unshift(
      {
        id: 'tianditu-vec',
        name: '天地图矢量',
        description: '国家地理信息公共服务平台矢量底图（WGS84）',
        tag: '天地图',
        style: createTiandituStyle(tdtTk, 'vec'),
      },
      {
        id: 'tianditu-img',
        name: '天地图影像',
        description: '天地图卫星影像 + 中文地名注记',
        tag: '影像',
        style: createTiandituStyle(tdtTk, 'img'),
      }
    );
  }

  const customStyleUrl = import.meta.env.VITE_CUSTOM_STYLE_URL?.trim();
  if (customStyleUrl) {
    options.unshift({
      id: 'custom-style',
      name: '自定义矢量样式',
      description: '通过 VITE_CUSTOM_STYLE_URL 配置的团队矢量底图',
      tag: '定制',
      style: customStyleUrl,
    });
  }

  return options;
};

/** 全局可选底图配置列表 */
export const BASEMAP_OPTIONS: BasemapOption[] = buildBasemapOptions();
/** 初始默认选中的底图 ID */
export const DEFAULT_BASEMAP_ID = BASEMAP_OPTIONS[0].id;

/** 按 ID 查找底图配置，未命中时回退至首个默认底图 */
export function getBasemapById(id: string): BasemapOption {
  return BASEMAP_OPTIONS.find((item) => item.id === id) || BASEMAP_OPTIONS[0];
}
