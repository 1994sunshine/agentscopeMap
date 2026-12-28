// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.agent.StreamEventBridge;
import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.client.AmapApiClient;
import com.agentscopemap.config.AmapProperties;
import com.agentscopemap.domain.dto.MapContextDto;
import com.agentscopemap.domain.dto.RouteSummaryDto;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.domain.event.MapActionType;
import com.agentscopemap.gis.CoordinateConverter;
import com.agentscopemap.gis.GeoJsonBuilder;
import com.agentscopemap.tool.amap.AmapPoiTools;
import com.agentscopemap.tool.amap.AmapRouteTools;
import com.agentscopemap.tool.map.MapControlTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AmapToolsDualChannelTest {

    @Mock
    private AmapApiClient amapApiClient;

    private ObjectMapper objectMapper;
    private CoordinateConverter coordinateConverter;
    private GeoJsonBuilder geoJsonBuilder;
    private AmapPoiTools poiTools;
    private AmapRouteTools routeTools;
    private MapControlTools mapControlTools;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();

        AmapProperties amapProps = new AmapProperties();
        amapProps.setCoordConvertToWgs84(true);
        coordinateConverter = new CoordinateConverter(amapProps);
        geoJsonBuilder = new GeoJsonBuilder();

        poiTools = new AmapPoiTools(amapApiClient, coordinateConverter, geoJsonBuilder);
        routeTools = new AmapRouteTools(amapApiClient, coordinateConverter, geoJsonBuilder);
        mapControlTools = new MapControlTools();
    }

    private MapTurnContext newTurnContext(MapContextDto mapCtx) {
        StreamEventBridge bridge = new StreamEventBridge("sess-test", new SseEmitter(60_000L), objectMapper, null, 204800, 0);
        return new MapTurnContext("sess-test", mapCtx, bridge);
    }

    @Test
    void poiSearchShouldPassTypesAndCitylimitSeparatelyAndEmitMarkers() {
        when(amapApiClient.queryTextSearch("咖啡馆", "杭州市", "050500", true)).thenReturn(Map.of(
                "status", "1",
                "suggestion", Map.of("keywords", List.of(), "cities", List.of(Map.of("name", "杭州市"))),
                "pois", List.of(Map.of(
                        "id", "B001",
                        "name", "西湖边咖啡馆",
                        "address", "北山街88号",
                        "location", "120.155100,30.260200",
                        "type", "餐饮服务;咖啡厅",
                        "typecode", "050500",
                        "cityname", "杭州市"
                ))
        ));

        MapTurnContext ctx = newTurnContext(null);
        Map<String, Object> result = poiTools.poiSearch("咖啡馆", "杭州市", "050500", true, ctx);

        verify(amapApiClient).queryTextSearch("咖啡馆", "杭州市", "050500", true);
        assertThat(result.get("totalFound")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> suggestion = (Map<String, Object>) result.get("suggestion");
        assertThat(suggestion).containsKey("cities").doesNotContainKey("ciytes");

        List<MapActionPayload> actions = ctx.getEventBridge().getRecordedMapActions();
        assertThat(actions).hasSize(1);
        assertThat(actions.get(0).action()).isEqualTo(MapActionType.RENDER_MARKERS.name());
        assertThat(actions.get(0).payload()).containsKeys("geojson", "bbox");
    }

    @Test
    void aroundSearchShouldIncludeLocationInReturnedPoisAndEmitMarkers() {
        when(amapApiClient.queryAroundSearch(anyString(), eq("地铁站"), eq(null), eq(800))).thenReturn(Map.of(
                "status", "1",
                "pois", List.of(Map.of(
                        "id", "B002",
                        "name", "西湖文化广场站",
                        "address", "地铁1号线",
                        "location", "120.165000,30.278000",
                        "distance", "260",
                        "typecode", "150500"
                ))
        ));

        MapTurnContext ctx = newTurnContext(null);
        Map<String, Object> result = poiTools.aroundSearch("120.164052,30.277000", "地铁站", null, 800, ctx);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> pois = (List<Map<String, Object>>) result.get("pois");
        assertThat(pois).hasSize(1);
        assertThat(pois.get(0)).containsKey("location");
        assertThat(ctx.getEventBridge().getRecordedMapActions()).hasSize(1);
    }

    @Test
    void drivingRouteShouldStripPolylineFromLlmAndEmitFullGeoJsonToMap() throws Exception {
        String longPolyline = "120.164000,30.275000;120.175000,30.278000;120.190000,30.285000;120.212000,30.291000";
        when(amapApiClient.queryDriving(anyString(), anyString(), any())).thenReturn(Map.of(
                "status", "1",
                "route", Map.of(
                        "origin", "120.164000,30.275000",
                        "destination", "120.212000,30.291000",
                        "paths", List.of(Map.of(
                                "distance", "6200",
                                "duration", "1080",
                                "strategy", "速度最快",
                                "tolls", "0",
                                "traffic_lights", "12",
                                "steps", List.of(Map.of(
                                        "instruction", "沿文晖路向东行驶 2.5 公里",
                                        "distance", "2500",
                                        "polyline", longPolyline
                                ))
                        ))
                )
        ));

        MapTurnContext ctx = newTurnContext(null);
        RouteSummaryDto summary = routeTools.drivingRoute("120.164000,30.275000", "120.212000,30.291000", null, ctx);

        // 1. LLM 通道不得包含原始折线坐标
        String llmJson = objectMapper.writeValueAsString(summary);
        assertThat(llmJson).doesNotContain("120.175").doesNotContain("120.190").doesNotContain("polyline");
        assertThat(summary.distanceMeters()).isEqualTo(6200L);
        assertThat(summary.durationSeconds()).isEqualTo(1080L);
        assertThat(summary.keySteps()).containsExactly("沿文晖路向东行驶 2.5 公里");

        // 2. 地图通道必须收到包含有效 GeoJSON 和 bbox 的 RENDER_ROUTE
        List<MapActionPayload> actions = ctx.getEventBridge().getRecordedMapActions();
        assertThat(actions).hasSize(1);
        assertThat(actions.get(0).action()).isEqualTo(MapActionType.RENDER_ROUTE.name());
        @SuppressWarnings("unchecked")
        Map<String, Object> geojson = (Map<String, Object>) actions.get(0).payload().get("geojson");
        assertThat(geojson.get("type")).isEqualTo("FeatureCollection");
        @SuppressWarnings("unchecked")
        List<Double> bbox = (List<Double>) actions.get(0).payload().get("bbox");
        assertThat(bbox).hasSize(4);
    }

    @Test
    void mapControlToolsShouldReadContextWithoutPollingAndEmitMapActions() {
        MapContextDto mapCtx = MapContextDto.builder()
                .center(MapContextDto.CenterDto.builder().lng(120.16).lat(30.25).build())
                .zoom(13.5)
                .pitch(30.0)
                .bearing(0.0)
                .layers(List.of(MapContextDto.LayerSummaryDto.builder()
                        .id("poi-markers").name("POI 点位").type("circle").color("#1677ff").visible(true).build()))
                .build();
        MapTurnContext ctx = newTurnContext(mapCtx);

        Map<String, Object> state = mapControlTools.getMapState(ctx);
        assertThat(state.get("available")).isEqualTo(true);
        assertThat(state.get("zoom")).isEqualTo(13.5);

        Map<String, Object> styles = mapControlTools.getMapStyleSummary(ctx);
        assertThat(styles.get("count")).isEqualTo(1);

        mapControlTools.updateMapState(120.20, 30.28, 15.0, 45.0, 10.0, ctx);
        mapControlTools.updateMapLayerStyle("poi-markers", "#ff4d4f", 0.85, true, ctx);

        List<MapActionPayload> actions = ctx.getEventBridge().getRecordedMapActions();
        assertThat(actions).extracting(MapActionPayload::action)
                .containsExactly(MapActionType.FLY_TO.name(), MapActionType.UPDATE_LAYER_STYLE.name());
    }

    @Test
    void multiStepPoiSearchShouldSetAppendTrueOnSubsequentEmitsAndSelfHealInvalidCoords() {
        when(amapApiClient.queryAroundSearch(anyString(), eq("地铁站"), eq(null), eq(1000))).thenReturn(Map.of(
                "status", "1",
                "pois", List.of(Map.of("id", "M1", "name", "陆家嘴地铁站", "location", "121.499,31.239"))
        ));
        when(amapApiClient.queryAroundSearch(anyString(), eq("咖啡馆"), eq(null), eq(1000))).thenReturn(Map.of(
                "status", "1",
                "pois", List.of(Map.of("id", "C1", "name", "陆家嘴咖啡", "location", "121.497,31.241"))
        ));

        MapTurnContext ctx = newTurnContext(null);
        poiTools.aroundSearch("121.495316,31.241910", "地铁站", null, 1000, ctx);
        poiTools.aroundSearch("121.495316,31.241910", "咖啡馆", null, 1000, ctx);

        List<MapActionPayload> actions = ctx.getEventBridge().getRecordedMapActions();
        assertThat(actions).hasSize(2);
        assertThat(actions.get(0).payload().get("append")).isEqualTo(false);
        assertThat(actions.get(1).payload().get("append")).isEqualTo(true);

        // 非法坐标应返回结构化自愈引导，而不是直接触发上游 API 报错
        Map<String, Object> badAround = poiTools.aroundSearch("上海东方明珠塔", "咖啡馆", null, 1000, ctx);
        assertThat(badAround.get("error")).isEqualTo(true);
        assertThat(String.valueOf(badAround.get("hint"))).contains("amap_geocode");

        RouteSummaryDto badRoute = routeTools.drivingRoute("上海东方明珠塔", "121.320,31.194", null, ctx);
        assertThat(badRoute.keySteps().get(0)).contains("amap_geocode");
    }
}
