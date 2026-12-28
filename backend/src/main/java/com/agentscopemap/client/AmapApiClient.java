// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.common.AmapServiceException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.config.AmapProperties;
import com.agentscopemap.metrics.AgentMapMetrics;
import com.agentscopemap.service.CacheStoreService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * 高德地图 REST API v3/v4 强类型 HTTP 客户端（基于 Spring Boot 3.5 {@link RestClient}）。
 * 彻底消除老项目 OkHttp 连接泄漏、网络异常返回空 Map 触发 NPE 以及参数错位问题，
 * 并针对不同只读接口接入差异化 TTL 的 Redis/内存缓存以节省高德配额与降低响应延迟。
 */
@Slf4j
@Component
public class AmapApiClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    /** 地理编码/逆地理编码结果相对稳定，缓存 24 小时 */
    private static final Duration TTL_GEOCODE = Duration.ofHours(24);
    /** POI 详情缓存 12 小时 */
    private static final Duration TTL_POI_DETAIL = Duration.ofHours(12);
    /** POI 关键词/周边搜索及 IP 定位缓存 6 小时 */
    private static final Duration TTL_POI_SEARCH = Duration.ofHours(6);
    /** 天气预报缓存 30 分钟 */
    private static final Duration TTL_WEATHER = Duration.ofMinutes(30);
    /** 路径规划与距离矩阵受实时路况影响，缓存 10 分钟 */
    private static final Duration TTL_ROUTE = Duration.ofMinutes(10);

    private final RestClient restClient;
    private final AmapProperties props;
    private final CacheStoreService cacheStore;
    private final ObjectMapper objectMapper;
    private final AgentMapMetrics metrics;

    public AmapApiClient(
            @Qualifier("amapRestClient") RestClient restClient,
            AmapProperties props,
            CacheStoreService cacheStore,
            ObjectMapper objectMapper,
            AgentMapMetrics metrics
    ) {
        this.restClient = restClient;
        this.props = props;
        this.cacheStore = cacheStore;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    /** 地理编码：根据结构化地址与可选城市名查询高德 GCJ-02 坐标（缓存 24h） */
    public Map<String, Object> queryGeocode(String address, String city) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("address", address);
        if (hasText(city)) {
            params.put("city", city.trim());
        }
        return getV3("v3/geocode/geo", "geocode", params, TTL_GEOCODE);
    }

    /** 逆地理编码：根据 GCJ-02 坐标字符串 {@code "lng,lat"} 查询行政区划与标准地址（缓存 24h） */
    public Map<String, Object> queryRegeocode(String location) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("location", location);
        params.put("extensions", "base");
        return getV3("v3/geocode/regeo", "regeocode", params, TTL_GEOCODE);
    }

    /** IP 定位：根据 IPv4 地址查询所属省市与行政区划矩形范围（缓存 6h） */
    public Map<String, Object> queryIpLocation(String ip) {
        Map<String, String> params = new LinkedHashMap<>();
        if (hasText(ip)) {
            params.put("ip", ip.trim());
        }
        return getV3("v3/ip", "ip", params, TTL_POI_SEARCH);
    }

    /** 天气预报查询：按城市名称或 adcode 查询未来多日天气（缓存 30min） */
    public Map<String, Object> queryWeather(String city) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("city", city);
        params.put("extensions", "all");
        return getV3("v3/weather/weatherInfo", "weather", params, TTL_WEATHER);
    }

    /**
     * 关键词 POI 搜索（修复老项目 B-09 缺陷：明确区分 {@code types} 分类编码与 {@code citylimit} 城市限定布尔值）。
     */
    public Map<String, Object> queryTextSearch(String keywords, String city, String types, Boolean citylimit) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("keywords", keywords);
        if (hasText(city)) {
            params.put("city", city.trim());
        }
        if (hasText(types)) {
            params.put("types", types.trim());
        }
        params.put("citylimit", String.valueOf(Boolean.TRUE.equals(citylimit)));
        params.put("extensions", "all");
        return getV3("v3/place/text", "poi_text", params, TTL_POI_SEARCH);
    }

    /** 周边 POI 检索：以 GCJ-02 坐标为中心按半径（默认 1000m，上限 50000m）搜索周边地点（缓存 6h） */
    public Map<String, Object> queryAroundSearch(String location, String keywords, String types, Integer radius) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("location", location);
        params.put("radius", String.valueOf(radius != null && radius > 0 ? Math.min(radius, 50000) : 1000));
        if (hasText(keywords)) {
            params.put("keywords", keywords.trim());
        }
        if (hasText(types)) {
            params.put("types", types.trim());
        }
        params.put("extensions", "all");
        return getV3("v3/place/around", "poi_around", params, TTL_POI_SEARCH);
    }

    /** POI 详情查询：按高德 POI ID 拉取评分、人均消费、商圈与图片信息（缓存 12h） */
    public Map<String, Object> queryPoiDetail(String id) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("id", id);
        return getV3("v3/place/detail", "poi_detail", params, TTL_POI_DETAIL);
    }

    /** 驾车路径规划（v3）：计算起终点驾车路线与分步折线（缓存 10min） */
    public Map<String, Object> queryDriving(String origin, String destination, String strategy) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("origin", origin);
        params.put("destination", destination);
        if (hasText(strategy)) {
            params.put("strategy", strategy.trim());
        }
        params.put("extensions", "all");
        return getV3("v3/direction/driving", "driving", params, TTL_ROUTE);
    }

    /** 步行路径规划（v3）：计算起终点步行轨迹与耗时（缓存 10min） */
    public Map<String, Object> queryWalking(String origin, String destination) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("origin", origin);
        params.put("destination", destination);
        return getV3("v3/direction/walking", "walking", params, TTL_ROUTE);
    }

    /** 骑行路径规划（v4）：计算起终点骑行路线与分步轨迹（缓存 10min） */
    public Map<String, Object> queryBicycling(String origin, String destination) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("origin", origin);
        params.put("destination", destination);
        return getV4("v4/direction/bicycling", "bicycling", params, TTL_ROUTE);
    }

    /** 公共交通综合规划（v3）：计算同城或跨城公交/地铁换乘与步行接驳方案（缓存 10min） */
    public Map<String, Object> queryTransit(String origin, String destination, String city, String cityd) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("origin", origin);
        params.put("destination", destination);
        if (hasText(city)) {
            params.put("city", city.trim());
        }
        if (hasText(cityd)) {
            params.put("cityd", cityd.trim());
        }
        return getV3("v3/direction/transit/integrated", "transit", params, TTL_ROUTE);
    }

    /** 批量距离测算（v3）：计算多个起点到同一终点的驾车/直线/步行距离与耗时（缓存 10min） */
    public Map<String, Object> queryDistance(String origins, String destination, String type) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("origins", origins);
        params.put("destination", destination);
        params.put("type", hasText(type) ? type.trim() : "1");
        return getV3("v3/distance", "distance", params, TTL_ROUTE);
    }

    /** 调用高德 v3 接口并严格校验 {@code status == "1"}，失败时抛出结构化 {@link AmapServiceException} */
    private Map<String, Object> getV3(String path, String cacheNamespace, Map<String, String> params, Duration ttl) {
        Map<String, Object> result = executeCachedGet(path, cacheNamespace, params, ttl);
        Object status = result.get("status");
        if (!"1".equals(String.valueOf(status))) {
            String info = result.get("info") != null ? String.valueOf(result.get("info")) : "UNKNOWN";
            String infocode = result.get("infocode") != null ? String.valueOf(result.get("infocode")) : "";
            throw new AmapServiceException("高德 API [" + cacheNamespace + "] 返回失败: " + info + " (" + infocode + ")");
        }
        return result;
    }

    /** 调用高德 v4 接口（如骑行规划）并校验 {@code errcode == 0} */
    private Map<String, Object> getV4(String path, String cacheNamespace, Map<String, String> params, Duration ttl) {
        Map<String, Object> result = executeCachedGet(path, cacheNamespace, params, ttl);
        Object errcode = result.get("errcode");
        String codeStr = errcode != null ? String.valueOf(errcode) : "";
        if (!"0".equals(codeStr) && !"0.0".equals(codeStr)) {
            String errmsg = result.get("errmsg") != null ? String.valueOf(result.get("errmsg")) : "UNKNOWN";
            throw new AmapServiceException("高德 v4 API [" + cacheNamespace + "] 返回失败: " + errmsg + " (" + codeStr + ")");
        }
        return result;
    }

    /** 带缓存查/回填逻辑的通用 GET 执行器，仅在业务状态码成功时写入缓存 */
    private Map<String, Object> executeCachedGet(String path, String cacheNamespace, Map<String, String> params, Duration ttl) {
        if (!hasText(props.getApiKey())) {
            throw new AmapServiceException(ErrorCode.AMAP_API_ERROR, "高德地图 API Key (AMAP_API_KEY) 未配置");
        }

        String cacheKey = buildCacheKey(cacheNamespace, params);
        Optional<String> cached = cacheStore.get(cacheKey);
        if (cached.isPresent()) {
            try {
                log.debug("Amap cache hit: {}", cacheKey);
                metrics.recordAmapRequest(cacheNamespace, "cache_hit");
                return objectMapper.readValue(cached.get(), MAP_TYPE);
            } catch (Exception ex) {
                log.warn("Invalid cached JSON for {}, refetching", cacheKey);
            }
        }

        String body;
        long startNanos = System.nanoTime();
        try {
            body = restClient.get()
                    .uri(uriBuilder -> buildUri(uriBuilder, path, params))
                    .retrieve()
                    .body(String.class);
        } catch (ResourceAccessException ex) {
            metrics.recordAmapRequest(cacheNamespace, "timeout");
            metrics.recordAmapHttpDuration(cacheNamespace, System.nanoTime() - startNanos);
            throw new AmapServiceException(ErrorCode.AMAP_TIMEOUT, "高德地图服务请求超时或网络不可达: " + ex.getMessage(), ex);
        } catch (RestClientException ex) {
            metrics.recordAmapRequest(cacheNamespace, "api_error");
            metrics.recordAmapHttpDuration(cacheNamespace, System.nanoTime() - startNanos);
            throw new AmapServiceException(ErrorCode.AMAP_API_ERROR, "高德地图 HTTP 请求失败: " + ex.getMessage(), ex);
        }
        metrics.recordAmapHttpDuration(cacheNamespace, System.nanoTime() - startNanos);

        if (!hasText(body)) {
            metrics.recordAmapRequest(cacheNamespace, "api_error");
            throw new AmapServiceException("高德地图服务返回空响应 (" + path + ")");
        }

        Map<String, Object> parsed;
        try {
            parsed = objectMapper.readValue(body, MAP_TYPE);
        } catch (Exception ex) {
            metrics.recordAmapRequest(cacheNamespace, "api_error");
            throw new AmapServiceException(ErrorCode.AMAP_API_ERROR, "高德地图返回 JSON 解析失败: " + ex.getMessage(), ex);
        }

        // 仅缓存高德返回成功的响应，避免错误码被缓存污染
        if ("1".equals(String.valueOf(parsed.get("status")))
                || "0".equals(String.valueOf(parsed.get("errcode")))
                || "0.0".equals(String.valueOf(parsed.get("errcode")))) {
            metrics.recordAmapRequest(cacheNamespace, "api_success");
            cacheStore.set(cacheKey, body, ttl);
        } else {
            metrics.recordAmapRequest(cacheNamespace, "api_error");
        }
        return parsed;
    }

    /** 组装携带高德 {@code key}、{@code source} 及业务查询参数的完整请求 URI */
    private java.net.URI buildUri(UriBuilder builder, String path, Map<String, String> params) {
        UriBuilder b = builder.path(path)
                .queryParam("key", props.getApiKey())
                .queryParam("source", props.getSource());
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() != null) {
                b.queryParam(e.getKey(), e.getValue());
            }
        }
        return b.build();
    }

    /** 按参数键字典序排序后计算 MD5，生成稳定缓存键 {@code amap:cache:{namespace}:{md5}} */
    private String buildCacheKey(String namespace, Map<String, String> params) {
        TreeMap<String, String> sorted = new TreeMap<>(params);
        StringBuilder sb = new StringBuilder();
        sorted.forEach((k, v) -> sb.append(k).append('=').append(v).append('&'));
        String md5 = DigestUtils.md5DigestAsHex(sb.toString().getBytes(StandardCharsets.UTF_8));
        return "amap:cache:" + namespace + ":" + md5;
    }

    /** 判断字符串非空且包含非空白字符 */
    private boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
