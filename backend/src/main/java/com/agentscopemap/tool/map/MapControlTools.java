// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool.map;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.domain.dto.MapContextDto;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.domain.event.MapActionType;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 前端交互式地图视图与图层操控工具集（彻底取代老项目的静态 Map + Thread.sleep 轮询机制）：
 * <ul>
 *     <li>读取类工具（{@code map_get_state} / {@code map_get_style_summary}）：零延迟直读前端随请求上报的 {@link MapTurnContext#getMapContext()}；</li>
 *     <li>控制类工具（{@code map_update_state} / {@code map_update_layer_style}）：校验参数范围后直接推送结构化 SSE {@code FLY_TO} / {@code UPDATE_LAYER_STYLE} 指令。</li>
 * </ul>
 */
@Component
public class MapControlTools {

    /** 读取前端地图实时状态快照（中心点、缩放、倾角、方位角、视野边界与当前画布覆盖物摘要） */
    @Tool(name = "map_get_state", description = "获取当前前端地图的中心点坐标、缩放级别、倾角、方位角和视野边界", readOnly = true)
    public Map<String, Object> getMapState(MapTurnContext turnContext) {
        MapContextDto ctx = turnContext != null ? turnContext.getMapContext() : null;
        if (ctx == null) {
            return Map.of("available", false, "message", "前端未上报当前地图状态快照");
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("available", true);
        if (ctx.getCenter() != null) {
            res.put("center", Map.of("lng", ctx.getCenter().getLng(), "lat", ctx.getCenter().getLat()));
        }
        if (ctx.getZoom() != null) {
            res.put("zoom", ctx.getZoom());
        }
        if (ctx.getPitch() != null) {
            res.put("pitch", ctx.getPitch());
        }
        if (ctx.getBearing() != null) {
            res.put("bearing", ctx.getBearing());
        }
        if (ctx.getBounds() != null) {
            res.put("bounds", ctx.getBounds());
        }
        if (ctx.getOverlays() != null) {
            res.put("overlays", ctx.getOverlays());
        }
        return res;
    }

    /** 读取前端上报的可编辑底图及 AI 叠加图层列表与样式摘要 */
    @Tool(name = "map_get_style_summary", description = "获取当前前端地图的可编辑图层列表与样式摘要（图层 ID、名称、类型、颜色、可见性）", readOnly = true)
    public Map<String, Object> getMapStyleSummary(MapTurnContext turnContext) {
        MapContextDto ctx = turnContext != null ? turnContext.getMapContext() : null;
        if (ctx == null || ctx.getLayers() == null || ctx.getLayers().isEmpty()) {
            return Map.of("available", false, "layers", List.of(), "message", "当前未上报可编辑图层信息");
        }
        return Map.of("available", true, "count", ctx.getLayers().size(), "layers", ctx.getLayers());
    }

    /** 校验经纬度/缩放/倾角/方位角范围后，通过 SSE 下发 {@code FLY_TO} 指令控制地图平滑飞跃定位 */
    @Tool(name = "map_update_state", description = "控制前端地图平滑飞行定位到指定经纬度、缩放级别、俯仰角或方位角")
    public Map<String, Object> updateMapState(
            @ToolParam(name = "longitude", description = "目标中心点经度（WGS84，-180 到 180）", required = false) Double longitude,
            @ToolParam(name = "latitude", description = "目标中心点纬度（WGS84，-90 到 90）", required = false) Double latitude,
            @ToolParam(name = "zoom", description = "缩放级别（0 到 24）", required = false) Double zoom,
            @ToolParam(name = "pitch", description = "地图俯仰角（0 到 85 度）", required = false) Double pitch,
            @ToolParam(name = "bearing", description = "地图方位角（-180 到 360 度）", required = false) Double bearing,
            MapTurnContext turnContext
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (longitude != null && latitude != null) {
            if (longitude < -180 || longitude > 180 || latitude < -90 || latitude > 90) {
                throw new IllegalArgumentException("经纬度超出合法范围");
            }
            payload.put("center", List.of(longitude, latitude));
            payload.put("lng", longitude);
            payload.put("lat", latitude);
        }
        if (zoom != null) {
            if (zoom < 0 || zoom > 24) {
                throw new IllegalArgumentException("zoom 必须在 0 到 24 之间");
            }
            payload.put("zoom", zoom);
        }
        if (pitch != null) {
            if (pitch < 0 || pitch > 85) {
                throw new IllegalArgumentException("pitch 必须在 0 到 85 之间");
            }
            payload.put("pitch", pitch);
        }
        if (bearing != null) {
            if (bearing < -180 || bearing > 360) {
                throw new IllegalArgumentException("bearing 必须在 -180 到 360 之间");
            }
            payload.put("bearing", bearing);
        }

        if (payload.isEmpty()) {
            return Map.of("updated", false, "message", "未提供任何需要更新的地图视角参数");
        }

        if (turnContext != null && turnContext.getEventBridge() != null) {
            turnContext.getEventBridge().emitMapAction(MapActionPayload.of(MapActionType.FLY_TO, payload));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("applied", payload);
        return result;
    }

    /** 校验目标图层与透明度范围后，通过 SSE 下发 {@code UPDATE_LAYER_STYLE} 动态修改图层配色、透明度或显隐 */
    @Tool(name = "map_update_layer_style", description = "动态修改前端地图指定图层的颜色、透明度或可见性")
    public Map<String, Object> updateMapLayerStyle(
            @ToolParam(name = "layerId", description = "目标图层 ID 或名称，如 poi-markers、route-line") String layerId,
            @ToolParam(name = "color", description = "目标颜色（HEX 或 CSS 颜色，如 #1677ff、#ff4d4f）", required = false) String color,
            @ToolParam(name = "opacity", description = "透明度（0.0 到 1.0）", required = false) Double opacity,
            @ToolParam(name = "visible", description = "是否显示该图层（true/false）", required = false) Boolean visible,
            MapTurnContext turnContext
    ) {
        if (layerId == null || layerId.isBlank()) {
            throw new IllegalArgumentException("layerId 不能为空");
        }
        if (opacity != null && (opacity < 0.0 || opacity > 1.0)) {
            throw new IllegalArgumentException("opacity 必须在 0.0 到 1.0 之间");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("layerId", layerId.trim());
        payload.put("layer", layerId.trim());
        if (color != null && !color.isBlank()) {
            payload.put("color", color.trim());
        }
        if (opacity != null) {
            payload.put("opacity", opacity);
        }
        if (visible != null) {
            payload.put("visible", visible);
        }

        if (turnContext != null && turnContext.getEventBridge() != null) {
            turnContext.getEventBridge().emitMapAction(MapActionPayload.of(MapActionType.UPDATE_LAYER_STYLE, payload));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("applied", payload);
        return result;
    }
}
