// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { PoiFeatureProps, PolygonFeatureProps, RouteFeatureProps } from '@/types/map';
import { ROUTE_MODE_STYLES } from '@/constants/mapLayers';
import { formatDistance, formatDuration } from '@/utils/geoHelper';

/** HTML 特殊字符转义，防止第三方 POI/路线字段在 Popup 中触发 XSS 注入 */
function escapeHtml(value: unknown): string {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

/** 仅放行 http/https 协议外链，拦截 javascript: 等非法协议 */
function isSafeHttpUrl(url: unknown): url is string {
  if (typeof url !== 'string') return false;
  return /^https?:\/\//i.test(url.trim());
}

/** 构建 POI 地图弹窗 HTML（展示名称、分类、距离、地址、电话、坐标及缩略图） */
export function buildPoiPopupHtml(props: PoiFeatureProps, lngLat?: [number, number]): string {
  const name = escapeHtml(props.name || '未命名地点');
  const category = props.category || props.type || '';
  const address = props.address ? escapeHtml(props.address) : '';
  const distance = formatDistance(props.distance);
  const tel = props.tel ? escapeHtml(props.tel) : '';
  const rating = props.rating ? escapeHtml(props.rating) : '';
  const photoHtml = isSafeHttpUrl(props.photoUrl)
    ? `<div class="asm-popup__photo"><img src="${escapeHtml(props.photoUrl)}" alt="${name}" loading="lazy" /></div>`
    : '';

  const metaItems: string[] = [];
  if (category) {
    metaItems.push(`<span class="asm-popup__tag">${escapeHtml(category)}</span>`);
  }
  if (distance) {
    metaItems.push(`<span class="asm-popup__tag asm-popup__tag--blue">距 ${escapeHtml(distance)}</span>`);
  }
  if (rating) {
    metaItems.push(`<span class="asm-popup__tag asm-popup__tag--amber">★ ${rating}</span>`);
  }

  const rows: string[] = [];
  if (address) {
    rows.push(`<div class="asm-popup__row"><span class="asm-popup__label">地址</span><span>${address}</span></div>`);
  }
  if (tel) {
    rows.push(`<div class="asm-popup__row"><span class="asm-popup__label">电话</span><span>${tel}</span></div>`);
  }
  if (lngLat) {
    rows.push(
      `<div class="asm-popup__row"><span class="asm-popup__label">坐标</span><span class="asm-popup__mono">${lngLat[0].toFixed(6)}, ${lngLat[1].toFixed(6)}</span></div>`
    );
  }

  return `
    <div class="asm-popup">
      ${photoHtml}
      <div class="asm-popup__title">${name}</div>
      ${metaItems.length ? `<div class="asm-popup__tags">${metaItems.join('')}</div>` : ''}
      ${rows.length ? `<div class="asm-popup__body">${rows.join('')}</div>` : ''}
    </div>
  `;
}

/** 构建出行路线弹窗 HTML（展示出行方式标签、总里程、预计耗时与说明） */
export function buildRoutePopupHtml(props: RouteFeatureProps): string {
  const mode = props.mode && props.mode in ROUTE_MODE_STYLES ? props.mode : 'driving';
  const modeMeta = ROUTE_MODE_STYLES[mode];
  const title = escapeHtml(props.name || props.label || modeMeta.label);
  const distance = props.distanceText || formatDistance(props.distanceMeters);
  const duration = props.durationText || formatDuration(props.durationSeconds);

  const rows: string[] = [];
  if (distance) {
    rows.push(`<div class="asm-popup__row"><span class="asm-popup__label">里程</span><span>${escapeHtml(distance)}</span></div>`);
  }
  if (duration) {
    rows.push(`<div class="asm-popup__row"><span class="asm-popup__label">耗时</span><span>${escapeHtml(duration)}</span></div>`);
  }
  if (props.instruction) {
    rows.push(`<div class="asm-popup__row"><span class="asm-popup__label">说明</span><span>${escapeHtml(props.instruction)}</span></div>`);
  }

  return `
    <div class="asm-popup">
      <div class="asm-popup__title">${title}</div>
      <div class="asm-popup__tags">
        <span class="asm-popup__tag" style="background:${modeMeta.casing};color:${modeMeta.color};">${escapeHtml(modeMeta.label)}</span>
      </div>
      ${rows.length ? `<div class="asm-popup__body">${rows.join('')}</div>` : ''}
    </div>
  `;
}

/** 构建通用多边形区域弹窗 HTML（展示区域名称与说明） */
export function buildPolygonPopupHtml(props: PolygonFeatureProps): string {
  const title = escapeHtml(props.name || '目标区域');
  const rows: string[] = [];
  if (props.description) {
    rows.push(`<div class="asm-popup__row"><span class="asm-popup__label">说明</span><span>${escapeHtml(props.description)}</span></div>`);
  }

  return `
    <div class="asm-popup">
      <div class="asm-popup__title">${title}</div>
      <div class="asm-popup__tags">
        <span class="asm-popup__tag asm-popup__tag--blue">地图区域</span>
      </div>
      ${rows.length ? `<div class="asm-popup__body">${rows.join('')}</div>` : ''}
    </div>
  `;
}
