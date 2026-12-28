// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool.amap;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.client.AmapApiClient;
import com.agentscopemap.domain.dto.RouteSummaryDto;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.domain.event.MapActionType;
import com.agentscopemap.gis.CoordinateConverter;
import com.agentscopemap.gis.GeoJsonBuilder;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 高德多模式路径规划与距离测算工具集（驾车、步行、骑行、公交地铁、距离矩阵），采用双通道输出：
 * <ul>
 *     <li>LLM 通道：仅返回不含原始轨迹折线（polyline）的精简 {@link RouteSummaryDto}，节省 80%+ Token；</li>
 *     <li>地图通道：将高德 GCJ-02 折线纠偏为 WGS84 GeoJSON LineString + 起终点 Point + bbox，经 SSE 实时推送 {@code RENDER_ROUTE}。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AmapRouteTools {

    /** 返回给大模型的最多关键导航步骤数 */
    private static final int MAX_KEY_STEPS = 8;

    private final AmapApiClient amapApiClient;
    private final CoordinateConverter coordinateConverter;
    private final GeoJsonBuilder geoJsonBuilder;

    /** 驾车路径规划工具：坐标纠偏后查询高德 v3 驾车路线，轨迹直推地图、摘要返给模型 */
    @Tool(name = "amap_driving", description = "驾车路径规划：计算两点间驾车路线并在地图上绘制完整轨迹，仅返回精简摘要", readOnly = true)
    public RouteSummaryDto drivingRoute(
            @ToolParam(name = "origin", description = "起点坐标 '经度,纬度'") String origin,
            @ToolParam(name = "destination", description = "终点坐标 '经度,纬度'") String destination,
            @ToolParam(name = "strategy", description = "驾车策略（可选，0=速度优先，2=距离优先，10=多策略默认）", required = false) String strategy,
            MapTurnContext turnContext
    ) {
        RouteSummaryDto invalid = validateRouteEndpoints("driving", origin, destination);
        if (invalid != null) {
            return invalid;
        }
        String amapOrigin = coordinateConverter.toAmapLocationString(origin);
        String amapDest = coordinateConverter.toAmapLocationString(destination);
        Map<String, Object> raw = amapApiClient.queryDriving(amapOrigin, amapDest, strategy);
        return processStandardRoute("driving", origin, destination, raw, "route", turnContext);
    }

    /** 步行路径规划工具：查询高德 v3 步行轨迹并双通道渲染 */
    @Tool(name = "amap_walking", description = "步行路径规划：计算两点间步行路线并在地图上绘制完整轨迹", readOnly = true)
    public RouteSummaryDto walkingRoute(
            @ToolParam(name = "origin", description = "起点坐标 '经度,纬度'") String origin,
            @ToolParam(name = "destination", description = "终点坐标 '经度,纬度'") String destination,
            MapTurnContext turnContext
    ) {
        RouteSummaryDto invalid = validateRouteEndpoints("walking", origin, destination);
        if (invalid != null) {
            return invalid;
        }
        String amapOrigin = coordinateConverter.toAmapLocationString(origin);
        String amapDest = coordinateConverter.toAmapLocationString(destination);
        Map<String, Object> raw = amapApiClient.queryWalking(amapOrigin, amapDest);
        return processStandardRoute("walking", origin, destination, raw, "route", turnContext);
    }

    /** 骑行路径规划工具：查询高德 v4 骑行轨迹并双通道渲染 */
    @Tool(name = "amap_bicycling", description = "骑行路径规划：计算两点间骑行路线并在地图上绘制完整轨迹", readOnly = true)
    public RouteSummaryDto bicyclingRoute(
            @ToolParam(name = "origin", description = "起点坐标 '经度,纬度'") String origin,
            @ToolParam(name = "destination", description = "终点坐标 '经度,纬度'") String destination,
            MapTurnContext turnContext
    ) {
        RouteSummaryDto invalid = validateRouteEndpoints("bicycling", origin, destination);
        if (invalid != null) {
            return invalid;
        }
        String amapOrigin = coordinateConverter.toAmapLocationString(origin);
        String amapDest = coordinateConverter.toAmapLocationString(destination);
        Map<String, Object> raw = amapApiClient.queryBicycling(amapOrigin, amapDest);
        return processStandardRoute("bicycling", origin, destination, raw, "data", turnContext);
    }

    /** 公交/地铁综合规划工具：分别解析步行接驳段与公交/地铁乘车段折线，分段推送地图绘制 */
    @Tool(name = "amap_transit", description = "公交/地铁综合路径规划：计算公共交通换乘方案并在地图上绘制步行与乘车轨迹", readOnly = true)
    public RouteSummaryDto transitRoute(
            @ToolParam(name = "origin", description = "起点坐标 '经度,纬度'") String origin,
            @ToolParam(name = "destination", description = "终点坐标 '经度,纬度'") String destination,
            @ToolParam(name = "city", description = "起点城市名称或 adcode，如：上海市") String city,
            @ToolParam(name = "cityd", description = "终点城市名称或 adcode（跨城必填，同城可选）", required = false) String cityd,
            MapTurnContext turnContext
    ) {
        RouteSummaryDto invalid = validateRouteEndpoints("transit", origin, destination);
        if (invalid != null) {
            return invalid;
        }
        String amapOrigin = coordinateConverter.toAmapLocationString(origin);
        String amapDest = coordinateConverter.toAmapLocationString(destination);
        Map<String, Object> raw = amapApiClient.queryTransit(amapOrigin, amapDest, city, cityd);

        Map<String, Object> route = asMap(raw.get("route"));
        List<Map<String, Object>> transits = asMapList(route != null ? route.get("transits") : null);
        if (transits.isEmpty()) {
            return new RouteSummaryDto("transit", origin, destination, 0, 0, "公交规划", null, null,
                    List.of("未找到可行的公共交通方案"), "未绘制路线");
        }

        Map<String, Object> best = transits.get(0);
        long totalDistance = parseLong(best.get("distance"), parseLong(route.get("distance"), 0));
        long totalDuration = parseLong(best.get("duration"), 0);
        long walkingDist = parseLong(best.get("walking_distance"), 0);
        String cost = best.get("cost") != null ? String.valueOf(best.get("cost")) : null;

        List<List<double[]>> segmentsCoords = new ArrayList<>();
        List<String> segmentTypes = new ArrayList<>();
        List<String> keySteps = new ArrayList<>();

        List<Map<String, Object>> segments = asMapList(best.get("segments"));
        for (Map<String, Object> seg : segments) {
            // 步行接驳段
            Map<String, Object> walking = asMap(seg.get("walking"));
            if (walking != null) {
                List<double[]> walkPts = new ArrayList<>();
                for (Map<String, Object> step : asMapList(walking.get("steps"))) {
                    walkPts.addAll(coordinateConverter.parseAndConvertPolyline(asString(step.get("polyline"))));
                    String instr = asString(step.get("instruction"));
                    if (instr != null && keySteps.size() < MAX_KEY_STEPS) {
                        keySteps.add("[步行] " + instr);
                    }
                }
                if (walkPts.size() >= 2) {
                    segmentsCoords.add(walkPts);
                    segmentTypes.add("walking");
                }
            }

            // 公交 / 地铁乘车段
            Map<String, Object> bus = asMap(seg.get("bus"));
            if (bus != null) {
                List<Map<String, Object>> buslines = asMapList(bus.get("buslines"));
                if (!buslines.isEmpty()) {
                    Map<String, Object> line = buslines.get(0);
                    List<double[]> busPts = coordinateConverter.parseAndConvertPolyline(asString(line.get("polyline")));
                    if (busPts.size() >= 2) {
                        segmentsCoords.add(busPts);
                        segmentTypes.add("transit");
                    }
                    String lineName = asString(line.get("name"));
                    Map<String, Object> depStop = asMap(line.get("departure_stop"));
                    Map<String, Object> arrStop = asMap(line.get("arrival_stop"));
                    String dep = depStop != null ? asString(depStop.get("name")) : "";
                    String arr = arrStop != null ? asString(arrStop.get("name")) : "";
                    if (lineName != null && keySteps.size() < MAX_KEY_STEPS) {
                        keySteps.add("[乘车] " + lineName + " (" + dep + " -> " + arr + ")");
                    }
                }
            }
        }

        double[] originPt = coordinateConverter.parseAndConvertLocation(asString(route.get("origin")));
        double[] destPt = coordinateConverter.parseAndConvertLocation(asString(route.get("destination")));

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("distanceMeters", totalDistance);
        meta.put("durationSeconds", totalDuration);
        meta.put("walkingDistanceMeters", walkingDist);
        if (cost != null) {
            meta.put("cost", cost);
        }

        emitRouteAction(turnContext, "transit", segmentsCoords, segmentTypes, originPt, destPt, meta);

        return new RouteSummaryDto(
                "transit",
                origin,
                destination,
                totalDistance,
                totalDuration,
                "公交/地铁换乘（步行约 " + walkingDist + " 米）",
                cost,
                null,
                keySteps,
                "已在地图上绘制公交/地铁及步行衔接路线并自动缩放视野"
        );
    }

    /** 批量距离测算工具：将多起点坐标逐一纠偏为 GCJ-02 后调用高德距离矩阵接口返回距离与耗时 */
    @Tool(name = "amap_distance", description = "距离测算：批量测算多个起点到终点的驾车、直线或步行距离与预计耗时", readOnly = true)
    public Map<String, Object> distance(
            @ToolParam(name = "origins", description = "起点坐标集合，多个坐标用 '|' 分隔，如 '121.49,31.24|121.47,31.23'") String origins,
            @ToolParam(name = "destination", description = "终点坐标 '经度,纬度'") String destination,
            @ToolParam(name = "type", description = "测算类型：1=驾车距离（默认），0=直线距离，3=步行距离", required = false) String type,
            MapTurnContext turnContext
    ) {
        if (origins == null || origins.isBlank() || !CoordinateConverter.isValidLocationString(destination)) {
            return Map.of(
                    "error", true,
                    "message", "origins 或 destination 坐标格式不合法，必须为 '经度,纬度' 数值坐标（多起点用 '|' 分隔）",
                    "hint", "请先调用 amap_geocode 获取各点经纬度后再重试 amap_distance"
            );
        }
        StringBuilder convertedOrigins = new StringBuilder();
        String[] parts = origins.split("\\|");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (!CoordinateConverter.isValidLocationString(part)) {
                return Map.of(
                        "error", true,
                        "message", "origins 中包含非法坐标: " + part + "，必须为 '经度,纬度' 数值格式",
                        "hint", "请先调用 amap_geocode 解析地名为经纬度后再重试 amap_distance"
                );
            }
            if (i > 0) {
                convertedOrigins.append('|');
            }
            convertedOrigins.append(coordinateConverter.toAmapLocationString(part));
        }
        String amapDest = coordinateConverter.toAmapLocationString(destination);
        Map<String, Object> raw = amapApiClient.queryDistance(convertedOrigins.toString(), amapDest, type);

        List<Map<String, Object>> cleaned = new ArrayList<>();
        for (Map<String, Object> r : asMapList(raw.get("results"))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("originId", r.get("origin_id"));
            item.put("destId", r.get("dest_id"));
            item.put("distanceMeters", parseLong(r.get("distance"), 0));
            item.put("durationSeconds", parseLong(r.get("duration"), 0));
            cleaned.add(item);
        }
        return Map.of("type", type != null && !type.isBlank() ? type : "1", "results", cleaned);
    }

    /** 校验路径起终点坐标合法性：非法时返回带自愈引导提示的结构化摘要，促使 ReAct 先调用 amap_geocode */
    private RouteSummaryDto validateRouteEndpoints(String mode, String origin, String destination) {
        boolean validOrigin = CoordinateConverter.isValidLocationString(origin);
        boolean validDest = CoordinateConverter.isValidLocationString(destination);
        if (validOrigin && validDest) {
            return null;
        }
        String detail = (!validOrigin ? "起点 origin=" + origin : "")
                + (!validOrigin && !validDest ? " 且 " : "")
                + (!validDest ? "终点 destination=" + destination : "");
        return new RouteSummaryDto(
                mode, origin, destination, 0, 0, "参数待修正", null, null,
                List.of("坐标格式不合法（" + detail + "），必须为 '经度,纬度' 数值格式；请先调用 amap_geocode 或 amap_poi_search 获取准确坐标后重新规划"),
                "未绘制路线（坐标格式待修正）"
        );
    }

    /**
     * 统一解析驾车（v3 route）、步行（v3 route）、骑行（v4 data）路径响应：
     * 剥离所有 step.polyline 生成完整 GeoJSON 推给前端，仅向大模型返回精简路径摘要。
     */
    private RouteSummaryDto processStandardRoute(
            String mode,
            String origin,
            String destination,
            Map<String, Object> raw,
            String rootKey,
            MapTurnContext turnContext
    ) {
        Map<String, Object> container = asMap(raw.get(rootKey));
        List<Map<String, Object>> paths = asMapList(container != null ? container.get("paths") : null);
        if (paths.isEmpty()) {
            return new RouteSummaryDto(mode, origin, destination, 0, 0, null, null, null,
                    List.of("未找到可行路线"), "未绘制路线");
        }

        Map<String, Object> primaryPath = paths.get(0);
        long distanceMeters = parseLong(primaryPath.get("distance"), 0);
        long durationSeconds = parseLong(primaryPath.get("duration"), 0);
        String strategy = asString(primaryPath.get("strategy"));
        String tolls = asString(primaryPath.get("tolls"));
        Integer trafficLights = primaryPath.get("traffic_lights") != null
                ? (int) parseLong(primaryPath.get("traffic_lights"), 0)
                : null;

        List<double[]> mergedLine = new ArrayList<>();
        List<String> keySteps = new ArrayList<>();
        for (Map<String, Object> step : asMapList(primaryPath.get("steps"))) {
            mergedLine.addAll(coordinateConverter.parseAndConvertPolyline(asString(step.get("polyline"))));
            String instruction = asString(step.get("instruction"));
            if (instruction != null && keySteps.size() < MAX_KEY_STEPS) {
                keySteps.add(instruction);
            }
        }

        double[] originPt = coordinateConverter.parseAndConvertLocation(asString(container.get("origin")));
        double[] destPt = coordinateConverter.parseAndConvertLocation(asString(container.get("destination")));

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("distanceMeters", distanceMeters);
        meta.put("durationSeconds", durationSeconds);
        if (strategy != null) {
            meta.put("strategy", strategy);
        }
        if (tolls != null) {
            meta.put("tolls", tolls);
        }
        if (trafficLights != null) {
            meta.put("trafficLights", trafficLights);
        }

        emitRouteAction(turnContext, mode, List.of(mergedLine), List.of(mode), originPt, destPt, meta);

        return new RouteSummaryDto(
                mode,
                origin,
                destination,
                distanceMeters,
                durationSeconds,
                strategy,
                tolls,
                trafficLights,
                keySteps,
                "已在地图上绘制 " + mode + " 完整轨迹（共 " + mergedLine.size() + " 个轨迹点）并自动缩放视野"
        );
    }

    /** 构建路线 GeoJSON 并通过 SSE 下发 RENDER_ROUTE 地图动作 */
    private void emitRouteAction(
            MapTurnContext turnContext,
            String mode,
            List<List<double[]>> segments,
            List<String> segmentTypes,
            double[] originPt,
            double[] destPt,
            Map<String, Object> meta
    ) {
        if (turnContext == null || turnContext.getEventBridge() == null) {
            return;
        }
        GeoJsonBuilder.GeoJsonResult gj = geoJsonBuilder.buildRouteFeatureCollection(
                mode, segments, segmentTypes, originPt, destPt, meta
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mode", mode);
        payload.put("geojson", gj.geojson());
        payload.put("bbox", gj.bbox());
        payload.putAll(meta);
        turnContext.getEventBridge().emitMapAction(MapActionPayload.of(MapActionType.RENDER_ROUTE, payload));
    }

    /** 安全将高德 JSON 节点转为 Map，非 Map 类型返回 {@code null} */
    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object obj) {
        return obj instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    /** 安全将高德 JSON 数组节点转为 Map 列表，非法或为空时返回空列表 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asMapList(Object obj) {
        if (!(obj instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                result.add((Map<String, Object>) m);
            }
        }
        return result;
    }

    /** 安全将字段值转为非空白字符串，空或空白返回 {@code null} */
    private String asString(Object obj) {
        if (obj == null) {
            return null;
        }
        String s = String.valueOf(obj);
        return s.isBlank() ? null : s;
    }

    /** 容错解析整数/浮点字符串为长整型（如高德距离与耗时秒数），失败时返回默认值 */
    private long parseLong(Object obj, long defaultVal) {
        if (obj == null) {
            return defaultVal;
        }
        try {
            return (long) Double.parseDouble(String.valueOf(obj));
        } catch (NumberFormatException ex) {
            return defaultVal;
        }
    }
}
