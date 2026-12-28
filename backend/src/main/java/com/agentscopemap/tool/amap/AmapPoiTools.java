// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool.amap;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.client.AmapApiClient;
import com.agentscopemap.domain.dto.PoiItemDto;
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
 * 重构后的高德 POI 检索工具集（关键词搜索、周边搜索、详情查询），采用“LLM 摘要 + 地图 GeoJSON”双通道输出：
 * <ul>
 *     <li>LLM 通道：仅返回精简字段且限制条数（最多 {@value #MAX_LLM_POIS} 条），降低上下文 Token 消耗；</li>
 *     <li>地图通道：将全量 POI 转换为 WGS84 GeoJSON 并推送 {@code RENDER_MARKERS} 指令供 MapLibre 渲染。</li>
 * </ul>
 * 同时根治了老项目 B-09（types 与 citylimit 参数错位）、B-10（周边搜索遗漏 location）与 B-11（ciytes 拼写错误）。
 */
@Component
@RequiredArgsConstructor
public class AmapPoiTools {

    /** 返回给大模型的单次最大 POI 条数上限（地图通道仍保留全量点位） */
    private static final int MAX_LLM_POIS = 12;

    private final AmapApiClient amapApiClient;
    private final CoordinateConverter coordinateConverter;
    private final GeoJsonBuilder geoJsonBuilder;

    /** 关键词 POI 搜索工具：全量点位转 WGS84 推送地图打点，仅返回前 {@value #MAX_LLM_POIS} 条精简摘要给模型 */
    @Tool(name = "amap_poi_search", description = "关键词 POI 搜索：按关键词、城市、POI 类型检索地点，并在地图上批量打点展示", readOnly = true)
    public Map<String, Object> poiSearch(
            @ToolParam(name = "keywords", description = "搜索关键词，如：东方明珠、咖啡馆、三甲医院") String keywords,
            @ToolParam(name = "city", description = "查询城市名称或 adcode（可选），如：上海市", required = false) String city,
            @ToolParam(name = "types", description = "POI 分类编码或类型名称（可选），如：050000（餐饮）", required = false) String types,
            @ToolParam(name = "citylimit", description = "是否仅返回指定城市内数据（可选，默认 false）", required = false) Boolean citylimit,
            MapTurnContext turnContext
    ) {
        Map<String, Object> raw = amapApiClient.queryTextSearch(keywords, city, types, citylimit);
        List<PoiItemDto> pois = extractPois(raw);
        emitPoiMarkers(turnContext, keywords, pois);

        // 修复历史版本 B-11 拼写错误：suggestion.ciytes -> suggestion.cities
        Map<String, Object> suggestion = extractSuggestion(raw);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("totalFound", pois.size());
        response.put("pois", pois.stream().limit(MAX_LLM_POIS).map(this::toCompactLlmPoi).toList());
        if (!suggestion.isEmpty()) {
            response.put("suggestion", suggestion);
        }
        response.put("mapRenderHint", "已在地图上标注 " + pois.size() + " 个地点并自动缩放视野");
        return response;
    }

    /** 周边 POI 搜索工具：将中心点 WGS84 纠偏为 GCJ-02 按半径检索，双通道返回摘要与全量地图点位 */
    @Tool(name = "amap_around_search", description = "周边 POI 搜索：以指定经纬度为中心、按半径检索周边兴趣点并在地图上打点", readOnly = true)
    public Map<String, Object> aroundSearch(
            @ToolParam(name = "location", description = "中心点坐标，格式为 '经度,纬度'，例如 '120.164052,30.254642'") String location,
            @ToolParam(name = "keywords", description = "搜索关键词，如：咖啡馆、停车场、地铁站", required = false) String keywords,
            @ToolParam(name = "types", description = "POI 分类编码（可选）", required = false) String types,
            @ToolParam(name = "radius", description = "搜索半径（米，默认 1000，最大 50000）", required = false) Integer radius,
            MapTurnContext turnContext
    ) {
        if (!CoordinateConverter.isValidLocationString(location)) {
            return Map.of(
                    "error", true,
                    "message", "location 参数格式不合法（收到: " + location + "），必须为 '经度,纬度' 数值坐标，例如 '121.495316,31.241910'",
                    "hint", "请先调用 amap_geocode 或 amap_poi_search 获取该地点的经纬度坐标，再重新调用 amap_around_search"
            );
        }
        String amapLoc = coordinateConverter.toAmapLocationString(location);
        Map<String, Object> raw = amapApiClient.queryAroundSearch(amapLoc, keywords, types, radius);
        List<PoiItemDto> pois = extractPois(raw);
        emitPoiMarkers(turnContext, keywords != null && !keywords.isBlank() ? keywords : "周边检索", pois);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("center", location);
        response.put("radiusMeters", radius != null && radius > 0 ? radius : 1000);
        response.put("totalFound", pois.size());
        response.put("pois", pois.stream().limit(MAX_LLM_POIS).map(this::toCompactLlmPoi).toList());
        response.put("mapRenderHint", "已在地图上标注周边 " + pois.size() + " 个地点");
        return response;
    }

    /** POI 详情查询工具：按高德 POI ID 拉取评分、人均消费、商圈与首图并在地图定位该点 */
    @Tool(name = "amap_poi_detail", description = "POI 详情查询：根据高德 POI ID 查询地点的详细评分、人均消费、商圈、地址与图片信息", readOnly = true)
    public Map<String, Object> poiDetail(
            @ToolParam(name = "id", description = "高德 POI ID，如 B023B14BX4") String id,
            MapTurnContext turnContext
    ) {
        Map<String, Object> raw = amapApiClient.queryPoiDetail(id);
        List<PoiItemDto> pois = extractPois(raw);
        if (pois.isEmpty()) {
            return Map.of("found", false, "message", "未找到对应 POI 详情: " + id);
        }
        PoiItemDto detail = pois.get(0);
        emitPoiMarkers(turnContext, detail.name(), List.of(detail));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("found", true);
        response.put("poi", detail);
        return response;
    }

    /** 将高德原始 pois 数组解析为强类型 WGS84 {@link PoiItemDto} 列表（保留坐标、距离、评分、首图等） */
    @SuppressWarnings("unchecked")
    private List<PoiItemDto> extractPois(Map<String, Object> raw) {
        Object poisObj = raw.get("pois");
        if (!(poisObj instanceof List<?> list)) {
            return List.of();
        }
        List<PoiItemDto> results = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            Map<String, Object> poi = (Map<String, Object>) map;
            String rawLoc = asString(poi.get("location"));
            double[] pt = coordinateConverter.parseAndConvertLocation(rawLoc);
            Double lng = pt != null ? pt[0] : null;
            Double lat = pt != null ? pt[1] : null;
            String normalizedLoc = pt != null ? (pt[0] + "," + pt[1]) : rawLoc;

            String photoUrl = null;
            Object photosObj = poi.get("photos");
            if (photosObj instanceof List<?> photos && !photos.isEmpty() && photos.get(0) instanceof Map<?, ?> photoMap) {
                photoUrl = asString(photoMap.get("url"));
            }

            String rating = null;
            String cost = null;
            Object bizExtObj = poi.get("biz_ext");
            if (bizExtObj instanceof Map<?, ?> bizExt) {
                rating = asString(bizExt.get("rating"));
                cost = asString(bizExt.get("cost"));
            }

            results.add(new PoiItemDto(
                    asString(poi.get("id")),
                    asString(poi.get("name")),
                    asString(poi.get("address")),
                    normalizedLoc,
                    lng,
                    lat,
                    asString(poi.get("type")),
                    asString(poi.get("typecode")),
                    asString(poi.get("distance")),
                    asString(poi.get("cityname")),
                    asString(poi.get("business_area")),
                    photoUrl,
                    rating,
                    cost
            ));
        }
        return results;
    }

    /** 提取高德检索建议（候选关键词与城市列表，修复旧版 cities 字段拼写问题） */
    @SuppressWarnings("unchecked")
    private Map<String, Object> extractSuggestion(Map<String, Object> raw) {
        Object sugObj = raw.get("suggestion");
        if (!(sugObj instanceof Map<?, ?> sug)) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (sug.get("keywords") != null) {
            out.put("keywords", sug.get("keywords"));
        }
        Object citiesObj = sug.get("cities");
        if (citiesObj instanceof List<?> cities && !cities.isEmpty()) {
            List<String> cityNames = new ArrayList<>();
            for (Object c : cities) {
                if (c instanceof Map<?, ?> cm && cm.get("name") != null) {
                    cityNames.add(String.valueOf(cm.get("name")));
                }
            }
            if (!cityNames.isEmpty()) {
                out.put("cities", cityNames);
            }
        }
        return out;
    }

    /** 通过 SSE 双通道推送全量 POI 的 GeoJSON 点集与外接矩形 bbox（同轮多步检索自动开启 append 叠加） */
    private void emitPoiMarkers(MapTurnContext turnContext, String title, List<PoiItemDto> pois) {
        if (turnContext == null || turnContext.getEventBridge() == null || pois.isEmpty()) {
            return;
        }
        boolean append = turnContext.nextMarkerEmitIndex() > 0;
        GeoJsonBuilder.GeoJsonResult gj = geoJsonBuilder.buildPoiFeatureCollection(pois);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("count", pois.size());
        payload.put("append", append);
        payload.put("geojson", gj.geojson());
        payload.put("bbox", gj.bbox());
        turnContext.getEventBridge().emitMapAction(MapActionPayload.of(MapActionType.RENDER_MARKERS, payload));
    }

    /** 裁剪单个 POI 字段用于返回大模型，避免冗余详情与图片 URL 占用过多 Token */
    private Map<String, Object> toCompactLlmPoi(PoiItemDto poi) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", poi.id());
        m.put("name", poi.name());
        if (poi.address() != null && !poi.address().isBlank()) {
            m.put("address", poi.address());
        }
        if (poi.location() != null && !poi.location().isBlank()) {
            m.put("location", poi.location());
        }
        if (poi.distance() != null && !poi.distance().isBlank()) {
            m.put("distanceMeters", poi.distance());
        }
        if (poi.type() != null && !poi.type().isBlank()) {
            m.put("type", poi.type());
        }
        if (poi.rating() != null && !poi.rating().isBlank()) {
            m.put("rating", poi.rating());
        }
        return m;
    }

    /** 安全提取字符串，兼容高德 API 将空字段序列化为空数组 {@code []} 的行为 */
    private String asString(Object obj) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof List<?> list) {
            return list.isEmpty() ? null : String.valueOf(list.get(0));
        }
        String s = String.valueOf(obj);
        return s.isBlank() ? null : s;
    }
}
