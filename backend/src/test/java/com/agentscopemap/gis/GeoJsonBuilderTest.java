// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.gis;

import com.agentscopemap.domain.dto.PoiItemDto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GeoJsonBuilderTest {

    private final GeoJsonBuilder builder = new GeoJsonBuilder();

    @Test
    void buildPoiFeatureCollectionShouldProduceValidGeoJsonAndBbox() {
        List<PoiItemDto> pois = List.of(
                new PoiItemDto("P1", "西湖文化广场", "中山北路", "120.16,30.27", 120.16, 30.27, "广场", "110100", null, "杭州市", null, null, "4.8", null),
                new PoiItemDto("P2", "杭州东站", "全福桥路", "120.21,30.29", 120.21, 30.29, "火车站", "150200", null, "杭州市", null, null, "4.7", null)
        );

        GeoJsonBuilder.GeoJsonResult result = builder.buildPoiFeatureCollection(pois);
        assertThat(result.geojson().get("type")).isEqualTo("FeatureCollection");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> features = (List<Map<String, Object>>) result.geojson().get("features");
        assertThat(features).hasSize(2);
        assertThat(result.bbox()).containsExactly(120.16, 30.27, 120.21, 30.29);
    }

    @Test
    void buildRouteFeatureCollectionShouldContainLineStringAndEndpoints() {
        List<double[]> seg = List.of(
                new double[]{120.16, 30.27},
                new double[]{120.18, 30.28},
                new double[]{120.21, 30.29}
        );

        GeoJsonBuilder.GeoJsonResult result = builder.buildRouteFeatureCollection(
                "driving",
                List.of(seg),
                List.of("driving"),
                new double[]{120.16, 30.27},
                new double[]{120.21, 30.29},
                Map.of("distanceMeters", 6200L)
        );

        assertThat(result.geojson().get("type")).isEqualTo("FeatureCollection");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> features = (List<Map<String, Object>>) result.geojson().get("features");
        assertThat(features).hasSize(3); // 1 LineString + origin + destination
        assertThat(result.bbox()).containsExactly(120.16, 30.27, 120.21, 30.29);
    }
}
