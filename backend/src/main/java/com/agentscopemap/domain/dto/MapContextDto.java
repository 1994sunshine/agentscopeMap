// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonSetter;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 前端每次发起对话时随请求体上报的实时地图上下文快照（用于实现零轮询地图状态读取）。
 * 兼容多种前端坐标/范围序列化格式（对象或数组形式 center、一维或二维数组 bounds、visibleLayers 别名）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class MapContextDto {

    /** 地图当前中心点（WGS84） */
    private CenterDto center;
    /** 当前缩放级别 */
    private Double zoom;
    /** 当前俯仰角（度） */
    private Double pitch;
    /** 当前方位角（度） */
    private Double bearing;
    /** 当前视口外接矩形 [west, south, east, north] */
    private List<Double> bounds;

    /** 当前地图可交互/可编辑图层列表（兼容前端 visibleLayers / visible_layers 命名） */
    @JsonAlias({"visibleLayers", "visible_layers"})
    private List<LayerSummaryDto> layers;

    /** 当前地图画布已渲染的精简 AI 覆盖物摘要（POI 序号/名称/坐标、路线与区域名称） */
    private OverlaySummaryDto overlays;

    /** 预留扩展字段 */
    private Map<String, Object> extra;

    /**
     * 兼容反序列化前端 MapLibre 传入的 center 字段：支持 {@code {"lng":120.16,"lat":30.25}}、
     * {@code {"longitude":...,"latitude":...}} 或二元数组 {@code [120.16, 30.25]}。
     */
    @JsonSetter("center")
    @SuppressWarnings("unchecked")
    public void setCenterFromJson(Object raw) {
        if (raw == null) {
            this.center = null;
            return;
        }
        if (raw instanceof CenterDto dto) {
            this.center = dto;
            return;
        }
        if (raw instanceof List<?> list && list.size() >= 2) {
            Double lng = toDouble(list.get(0));
            Double lat = toDouble(list.get(1));
            if (lng != null && lat != null) {
                this.center = new CenterDto(lng, lat);
            }
            return;
        }
        if (raw instanceof Map<?, ?> map) {
            Double lng = toDouble(map.get("lng"));
            if (lng == null) {
                lng = toDouble(map.get("longitude"));
            }
            Double lat = toDouble(map.get("lat"));
            if (lat == null) {
                lat = toDouble(map.get("latitude"));
            }
            if (lng != null && lat != null) {
                this.center = new CenterDto(lng, lat);
            }
        }
    }

    /**
     * 兼容反序列化视口边界 bounds：支持扁平四元数组 {@code [west, south, east, north]}
     * 或 MapLibre {@code LngLatBounds.toArray()} 返回的嵌套二维数组 {@code [[west, south], [east, north]]}。
     */
    @JsonSetter("bounds")
    public void setBoundsFromJson(Object raw) {
        if (raw == null) {
            this.bounds = null;
            return;
        }
        if (raw instanceof List<?> list) {
            List<Double> flat = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof List<?> nested) {
                    for (Object coord : nested) {
                        Double d = toDouble(coord);
                        if (d != null) {
                            flat.add(d);
                        }
                    }
                } else {
                    Double d = toDouble(item);
                    if (d != null) {
                        flat.add(d);
                    }
                }
            }
            this.bounds = flat;
        }
    }

    /** 将数值或数字字符串安全解析为 {@link Double}，非法值返回 {@code null} */
    private static Double toDouble(Object v) {
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException ex) {
                // 非法数值字符串按缺失坐标处理，由调用方安全忽略
                return null;
            }
        }
        return null;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CenterDto {
        private Double lng;
        private Double lat;
    }

    /** 前端单个可操控图层摘要（同时兼容布尔 {@code visible} 与 MapLibre 规范字符串 {@code visibility}） */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LayerSummaryDto {
        private String id;
        private String name;
        private String type;
        private String source;
        private Boolean visible;
        private String visibility;
        private String color;
        private Double opacity;
        private Map<String, Object> paint;

        /** 统一返回图层可见性布尔值（优先 {@code visible}，其次由 {@code visibility != "none"} 推导） */
        public Boolean getVisible() {
            if (visible != null) {
                return visible;
            }
            if (visibility != null) {
                return !"none".equalsIgnoreCase(visibility);
            }
            return null;
        }
    }

    /** 当前画布已渲染覆盖物精简摘要（严禁携带完整折线坐标，控制上下文体积） */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OverlaySummaryDto {
        private List<OverlayMarkerDto> markers;
        private List<OverlayRouteDto> routes;
        private List<OverlayPolygonDto> polygons;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OverlayMarkerDto {
        private Integer index;
        private String name;
        private Double lng;
        private Double lat;
        private String address;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OverlayRouteDto {
        private String mode;
        private String summary;
        private String origin;
        private String destination;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OverlayPolygonDto {
        private String name;
    }
}
