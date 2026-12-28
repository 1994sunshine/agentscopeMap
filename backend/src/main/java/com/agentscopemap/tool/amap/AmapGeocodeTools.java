// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool.amap;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.client.AmapApiClient;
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
 * 高德地理编码、逆地理编码与 IP 定位工具集。
 * 统一自动完成 GCJ-02 与 WGS84 坐标双向转换，并在地理编码成功时下发 {@code RENDER_MARKERS} 地图定位指令。
 */
@Component
@RequiredArgsConstructor
public class AmapGeocodeTools {

    private final AmapApiClient amapApiClient;
    private final CoordinateConverter coordinateConverter;
    private final GeoJsonBuilder geoJsonBuilder;

    /** 地理编码工具：调用高德接口解析地址为 WGS84 坐标，并将首个匹配点推送至前端地图打点聚焦 */
    @Tool(name = "amap_geocode", description = "地理编码：将详细的结构化地址转换为经纬度坐标（WGS84）并在地图上标记定位", readOnly = true)
    public Map<String, Object> geocode(
            @ToolParam(name = "address", description = "结构化地址，如：东方明珠广播电视塔、陆家嘴中心") String address,
            @ToolParam(name = "city", description = "指定查询的城市（可选，如：上海市）", required = false) String city,
            MapTurnContext turnContext
    ) {
        Map<String, Object> raw = amapApiClient.queryGeocode(address, city);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> geocodes = (List<Map<String, Object>>) raw.get("geocodes");

        List<Map<String, Object>> items = new ArrayList<>();
        if (geocodes != null) {
            for (Map<String, Object> g : geocodes) {
                String rawLoc = stringOrNull(g.get("location"));
                double[] pt = coordinateConverter.parseAndConvertLocation(rawLoc);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("formattedAddress", stringOrNull(g.get("formatted_address")));
                item.put("province", stringOrNull(g.get("province")));
                item.put("city", stringOrNull(g.get("city")));
                item.put("district", stringOrNull(g.get("district")));
                item.put("adcode", stringOrNull(g.get("adcode")));
                if (pt != null) {
                    item.put("location", pt[0] + "," + pt[1]);
                    item.put("lng", pt[0]);
                    item.put("lat", pt[1]);
                }
                items.add(item);
            }
        }

        // 向前端地图下发首个匹配地点的打点与聚焦指令
        if (turnContext != null && turnContext.getEventBridge() != null && !items.isEmpty()) {
            Map<String, Object> first = items.get(0);
            if (first.get("lng") instanceof Double lng && first.get("lat") instanceof Double lat) {
                String label = first.get("formattedAddress") != null ? String.valueOf(first.get("formattedAddress")) : address;
                GeoJsonBuilder.GeoJsonResult gj = geoJsonBuilder.buildSingleMarker(label, label, lng, lat, Map.of("source", "geocode"));
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("title", address);
                payload.put("append", turnContext.nextMarkerEmitIndex() > 0);
                payload.put("geojson", gj.geojson());
                payload.put("bbox", gj.bbox());
                payload.put("zoom", 15);
                turnContext.getEventBridge().emitMapAction(MapActionPayload.of(MapActionType.RENDER_MARKERS, payload));
            }
        }

        return Map.of("count", items.size(), "geocodes", items);
    }

    /** 逆地理编码工具：先将输入 WGS84 坐标纠偏为 GCJ-02，再查询高德返回省市区街道与标准地址 */
    @Tool(name = "amap_regeocode", description = "逆地理编码：将经纬度坐标（经度,纬度）转换为详细行政区划与标准地址", readOnly = true)
    public Map<String, Object> regeocode(
            @ToolParam(name = "location", description = "经纬度坐标，格式为 '经度,纬度'，例如 '121.495316,31.241910'") String location,
            MapTurnContext turnContext
    ) {
        if (!CoordinateConverter.isValidLocationString(location)) {
            return Map.of(
                    "error", true,
                    "message", "location 参数格式不合法（收到: " + location + "），必须为 '经度,纬度' 数值坐标",
                    "hint", "若您持有的是地名或地址，请改用 amap_geocode 工具"
            );
        }
        String amapLoc = coordinateConverter.toAmapLocationString(location);
        Map<String, Object> raw = amapApiClient.queryRegeocode(amapLoc);
        @SuppressWarnings("unchecked")
        Map<String, Object> regeo = (Map<String, Object>) raw.get("regeocode");
        if (regeo == null) {
            return Map.of("formattedAddress", "", "province", "", "city", "", "district", "");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> comp = (Map<String, Object>) regeo.get("addressComponent");

        // 修复历史版本 B-11 拼写错误：provice -> province
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("formattedAddress", stringOrNull(regeo.get("formatted_address")));
        if (comp != null) {
            res.put("country", stringOrNull(comp.get("country")));
            res.put("province", stringOrNull(comp.get("province")));
            res.put("city", stringOrNull(comp.get("city")));
            res.put("district", stringOrNull(comp.get("district")));
            res.put("township", stringOrNull(comp.get("township")));
            res.put("adcode", stringOrNull(comp.get("adcode")));
        }
        return res;
    }

    /** IP 定位工具：查询指定 IPv4（或当前出口 IP）归属的省市与行政区划矩形范围 */
    @Tool(name = "amap_ip_location", description = "IP 定位：根据 IP 地址查询所属省市与行政区划范围", readOnly = true)
    public Map<String, Object> ipLocation(
            @ToolParam(name = "ip", description = "需要定位的 IPv4 地址（可选，不传则定位当前出口 IP）", required = false) String ip,
            MapTurnContext turnContext
    ) {
        Map<String, Object> raw = amapApiClient.queryIpLocation(ip);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ip", ip != null ? ip : stringOrNull(raw.get("ip")));
        res.put("province", stringOrNull(raw.get("province")));
        res.put("city", stringOrNull(raw.get("city")));
        res.put("adcode", stringOrNull(raw.get("adcode")));
        res.put("rectangle", stringOrNull(raw.get("rectangle")));
        return res;
    }

    /** 将高德 JSON 值转为字符串，兼容高德空值返回空数组 {@code []} 的特殊格式 */
    private String stringOrNull(Object obj) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof List<?> list && list.isEmpty()) {
            return "";
        }
        return String.valueOf(obj);
    }
}
