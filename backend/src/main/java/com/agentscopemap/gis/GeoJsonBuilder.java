// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.gis;

import com.agentscopemap.domain.dto.PoiItemDto;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RFC 7946 标准 GeoJSON 构建器。
 * 负责将 POI 点集与路径折线段封装为标准 {@code FeatureCollection}，
 * 并同步计算 {@code [minLng, minLat, maxLng, maxLat]} 外接矩形（bbox）供前端 MapLibre {@code fitBounds} 自动缩放。
 */
@Component
public class GeoJsonBuilder {

    /** GeoJSON 构建结果，包含标准 FeatureCollection 映射与四元组外接矩形 bbox */
    public record GeoJsonResult(Map<String, Object> geojson, List<Double> bbox) {
    }

    /** 将 POI 列表转换为 Point 要素集合与外接矩形 */
    public GeoJsonResult buildPoiFeatureCollection(List<PoiItemDto> pois) {
        List<Map<String, Object>> features = new ArrayList<>();
        BboxAccumulator bbox = new BboxAccumulator();

        if (pois != null) {
            for (int i = 0; i < pois.size(); i++) {
                PoiItemDto poi = pois.get(i);
                if (poi.lng() == null || poi.lat() == null) {
                    continue;
                }
                bbox.include(poi.lng(), poi.lat());

                Map<String, Object> props = new LinkedHashMap<>();
                props.put("index", i + 1);
                if (poi.id() != null) {
                    props.put("id", poi.id());
                }
                if (poi.name() != null) {
                    props.put("name", poi.name());
                }
                if (poi.address() != null) {
                    props.put("address", poi.address());
                }
                if (poi.type() != null) {
                    props.put("type", poi.type());
                }
                if (poi.typecode() != null) {
                    props.put("typecode", poi.typecode());
                }
                if (poi.distance() != null) {
                    props.put("distance", poi.distance());
                }
                if (poi.city() != null) {
                    props.put("city", poi.city());
                }
                if (poi.businessArea() != null) {
                    props.put("businessArea", poi.businessArea());
                }
                if (poi.photoUrl() != null) {
                    props.put("photoUrl", poi.photoUrl());
                }
                if (poi.rating() != null) {
                    props.put("rating", poi.rating());
                }
                if (poi.cost() != null) {
                    props.put("cost", poi.cost());
                }

                features.add(pointFeature(poi.lng(), poi.lat(), props));
            }
        }

        return new GeoJsonResult(featureCollection(features), bbox.toList());
    }

    /** 构建单个定位标记点的 GeoJSON FeatureCollection（常用于地理编码结果定位） */
    public GeoJsonResult buildSingleMarker(String name, String address, double lng, double lat, Map<String, Object> extraProps) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", name);
        if (address != null) {
            props.put("address", address);
        }
        if (extraProps != null) {
            props.putAll(extraProps);
        }
        List<Map<String, Object>> features = List.of(pointFeature(lng, lat, props));
        return new GeoJsonResult(featureCollection(features), List.of(lng, lat, lng, lat));
    }

    /**
     * 构建路径规划的 GeoJSON 要素集合：包含分段 {@code LineString}（自动去重相邻重复点）
     * 以及起终点 {@code Point} 要素（{@code role = origin / destination}）。
     */
    public GeoJsonResult buildRouteFeatureCollection(
            String mode,
            List<List<double[]>> segments,
            List<String> segmentTypes,
            double[] originPoint,
            double[] destinationPoint,
            Map<String, Object> routeMeta
    ) {
        List<Map<String, Object>> features = new ArrayList<>();
        BboxAccumulator bbox = new BboxAccumulator();

        if (segments != null) {
            for (int i = 0; i < segments.size(); i++) {
                List<double[]> raw = segments.get(i);
                if (raw == null || raw.size() < 2) {
                    continue;
                }
                List<List<Double>> coords = new ArrayList<>(raw.size());
                double[] prev = null;
                for (double[] pt : raw) {
                    if (prev != null && prev[0] == pt[0] && prev[1] == pt[1]) {
                        continue;
                    }
                    coords.add(List.of(pt[0], pt[1]));
                    bbox.include(pt[0], pt[1]);
                    prev = pt;
                }
                if (coords.size() < 2) {
                    continue;
                }
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("featureType", "route_line");
                props.put("mode", mode);
                props.put("segmentIndex", i);
                if (segmentTypes != null && i < segmentTypes.size() && segmentTypes.get(i) != null) {
                    props.put("segmentType", segmentTypes.get(i));
                }
                if (routeMeta != null) {
                    props.putAll(routeMeta);
                }

                Map<String, Object> geometry = new LinkedHashMap<>();
                geometry.put("type", "LineString");
                geometry.put("coordinates", coords);

                Map<String, Object> feature = new LinkedHashMap<>();
                feature.put("type", "Feature");
                feature.put("geometry", geometry);
                feature.put("properties", props);
                features.add(feature);
            }
        }

        if (originPoint != null && originPoint.length == 2) {
            bbox.include(originPoint[0], originPoint[1]);
            Map<String, Object> originProps = new LinkedHashMap<>();
            originProps.put("featureType", "route_endpoint");
            originProps.put("role", "origin");
            originProps.put("name", "起点");
            features.add(pointFeature(originPoint[0], originPoint[1], originProps));
        }

        if (destinationPoint != null && destinationPoint.length == 2) {
            bbox.include(destinationPoint[0], destinationPoint[1]);
            Map<String, Object> destProps = new LinkedHashMap<>();
            destProps.put("featureType", "route_endpoint");
            destProps.put("role", "destination");
            destProps.put("name", "终点");
            features.add(pointFeature(destinationPoint[0], destinationPoint[1], destProps));
        }

        return new GeoJsonResult(featureCollection(features), bbox.toList());
    }

    /** 构造单个 GeoJSON {@code Point} 要素节点 */
    private Map<String, Object> pointFeature(double lng, double lat, Map<String, Object> props) {
        Map<String, Object> geom = new LinkedHashMap<>();
        geom.put("type", "Point");
        geom.put("coordinates", List.of(lng, lat));

        Map<String, Object> feature = new LinkedHashMap<>();
        feature.put("type", "Feature");
        feature.put("geometry", geom);
        feature.put("properties", props);
        return feature;
    }

    /** 将要素列表封装为标准 GeoJSON {@code FeatureCollection} 对象 */
    private Map<String, Object> featureCollection(List<Map<String, Object>> features) {
        Map<String, Object> fc = new LinkedHashMap<>();
        fc.put("type", "FeatureCollection");
        fc.put("features", features);
        return fc;
    }

    /** 流式外接矩形（Bounding Box）累积器 */
    private static class BboxAccumulator {
        private double minLng = Double.POSITIVE_INFINITY;
        private double minLat = Double.POSITIVE_INFINITY;
        private double maxLng = Double.NEGATIVE_INFINITY;
        private double maxLat = Double.NEGATIVE_INFINITY;
        private boolean hasPoints = false;

        void include(double lng, double lat) {
            hasPoints = true;
            if (lng < minLng) {
                minLng = lng;
            }
            if (lat < minLat) {
                minLat = lat;
            }
            if (lng > maxLng) {
                maxLng = lng;
            }
            if (lat > maxLat) {
                maxLat = lat;
            }
        }

        List<Double> toList() {
            if (!hasPoints) {
                return List.of();
            }
            return List.of(minLng, minLat, maxLng, maxLat);
        }
    }
}
