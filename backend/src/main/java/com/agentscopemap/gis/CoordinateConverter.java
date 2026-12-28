// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.gis;

import com.agentscopemap.config.AmapProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * GCJ-02（高德火星坐标系）与 WGS84（EPSG:4326，MapLibre 标准底图坐标系）双向坐标转换器。
 * 转换行为由全局配置 {@code amap.coord-convert-to-wgs84} 控制；若后续切换为高德自有瓦片底图，关闭开关即可零代码适配。
 */
@Component
@RequiredArgsConstructor
public class CoordinateConverter {

    private static final double PI = Math.PI;
    /** 克拉索夫斯基（Krasovsky 1940）椭球长半轴（米） */
    private static final double A = 6378245.0;
    /** 克拉索夫斯基椭球第一偏心率平方 */
    private static final double EE = 0.00669342162296594323;

    private final AmapProperties amapProperties;

    /** 判断当前是否开启了 GCJ-02 与 WGS84 自动纠偏开关 */
    public boolean isConvertEnabled() {
        return amapProperties != null && amapProperties.isCoordConvertToWgs84();
    }

    /**
     * 将高德返回的 GCJ-02 坐标转为前端地图目标坐标系（开启开关时转为 WGS84）。
     *
     * @return {@code [lng, lat]}（保留 6 位小数）
     */
    public double[] fromAmap(double gcjLng, double gcjLat) {
        if (!isConvertEnabled()) {
            return new double[]{round6(gcjLng), round6(gcjLat)};
        }
        return gcj02ToWgs84(gcjLng, gcjLat);
    }

    /**
     * 将前端或大模型传入的 WGS84 坐标转为高德接口所需的 GCJ-02 坐标。
     *
     * @return {@code [lng, lat]}（保留 6 位小数）
     */
    public double[] toAmap(double wgsLng, double wgsLat) {
        if (!isConvertEnabled()) {
            return new double[]{round6(wgsLng), round6(wgsLat)};
        }
        return wgs84ToGcj02(wgsLng, wgsLat);
    }

    /**
     * 校验坐标字符串是否为合法的 {@code "经度,纬度"} 数值格式（经度 [-180,180]、纬度 [-90,90]）。
     */
    public static boolean isValidLocationString(String location) {
        if (location == null || location.isBlank()) {
            return false;
        }
        String[] parts = location.trim().split(",");
        if (parts.length != 2) {
            return false;
        }
        try {
            double lng = Double.parseDouble(parts[0].trim());
            double lat = Double.parseDouble(parts[1].trim());
            return Double.isFinite(lng) && Double.isFinite(lat)
                    && lng >= -180.0 && lng <= 180.0
                    && lat >= -90.0 && lat <= 90.0;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /**
     * 将 WGS84 格式的 {@code "经度,纬度"} 字符串转换为高德 API 所需的 GCJ-02 字符串。
     */
    public String toAmapLocationString(String location) {
        if (location == null || location.isBlank() || !isConvertEnabled()) {
            return location;
        }
        String[] parts = location.trim().split(",");
        if (parts.length != 2) {
            return location;
        }
        try {
            double lng = Double.parseDouble(parts[0].trim());
            double lat = Double.parseDouble(parts[1].trim());
            double[] gcj = toAmap(lng, lat);
            return gcj[0] + "," + gcj[1];
        } catch (NumberFormatException e) {
            return location;
        }
    }

    /**
     * 解析高德返回的 {@code "经度,纬度"} 字符串并转换至目标坐标系 {@code [lng, lat]}。
     */
    public double[] parseAndConvertLocation(String location) {
        if (location == null || location.isBlank()) {
            return null;
        }
        String[] parts = location.trim().split(",");
        if (parts.length != 2) {
            return null;
        }
        try {
            double lng = Double.parseDouble(parts[0].trim());
            double lat = Double.parseDouble(parts[1].trim());
            return fromAmap(lng, lat);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析高德分号分隔的路径折线串（{@code "lng1,lat1;lng2,lat2;..."}）并逐点纠偏为目标坐标系点列。
     */
    public List<double[]> parseAndConvertPolyline(String polyline) {
        List<double[]> coords = new ArrayList<>();
        if (polyline == null || polyline.isBlank()) {
            return coords;
        }
        String[] pairs = polyline.split(";");
        for (String pair : pairs) {
            double[] pt = parseAndConvertLocation(pair);
            if (pt != null) {
                coords.add(pt);
            }
        }
        return coords;
    }

    /** 将 WGS84 坐标正向加密转换为高德 GCJ-02 火星坐标（境外坐标原样返回，保留 6 位小数） */
    public static double[] wgs84ToGcj02(double wgsLng, double wgsLat) {
        if (outOfChina(wgsLng, wgsLat)) {
            return new double[]{round6(wgsLng), round6(wgsLat)};
        }
        double[] d = delta(wgsLng, wgsLat);
        return new double[]{round6(wgsLng + d[0]), round6(wgsLat + d[1])};
    }

    /**
     * 高精度 GCJ-02 转 WGS84（不动点迭代 3 次，残差收敛至 1e-8 度，地面误差约 0.1 米内）。
     */
    public static double[] gcj02ToWgs84(double gcjLng, double gcjLat) {
        if (outOfChina(gcjLng, gcjLat)) {
            return new double[]{round6(gcjLng), round6(gcjLat)};
        }
        double wgsLng = gcjLng;
        double wgsLat = gcjLat;
        for (int i = 0; i < 3; i++) {
            double[] gcjEstimate = wgs84ToGcj02Raw(wgsLng, wgsLat);
            double dLng = gcjEstimate[0] - gcjLng;
            double dLat = gcjEstimate[1] - gcjLat;
            wgsLng -= dLng;
            wgsLat -= dLat;
            if (Math.abs(dLng) < 1e-8 && Math.abs(dLat) < 1e-8) {
                break;
            }
        }
        return new double[]{round6(wgsLng), round6(wgsLat)};
    }

    /** 不做四舍五入的 WGS84 -> GCJ-02 正向估算，供逆向迭代纠偏循环内部使用 */
    private static double[] wgs84ToGcj02Raw(double wgsLng, double wgsLat) {
        double[] d = delta(wgsLng, wgsLat);
        return new double[]{wgsLng + d[0], wgsLat + d[1]};
    }

    /** 基于克拉索夫斯基椭球模型计算指定经纬度处的火星坐标偏移量 {@code [dLng, dLat]} */
    private static double[] delta(double lng, double lat) {
        double dLat = transformLat(lng - 105.0, lat - 35.0);
        double dLng = transformLng(lng - 105.0, lat - 35.0);
        double radLat = lat / 180.0 * PI;
        double magic = Math.sin(radLat);
        magic = 1 - EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI);
        dLng = (dLng * 180.0) / (A / sqrtMagic * Math.cos(radLat) * PI);
        return new double[]{dLng, dLat};
    }

    /** GCJ-02 纬度非线性偏移多项式 */
    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * PI) + 320 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    /** GCJ-02 经度非线性偏移多项式 */
    private static double transformLng(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
        return ret;
    }

    /** 判断坐标是否位于中国大陆粗略外接矩形之外（境外坐标不做火星偏移） */
    public static boolean outOfChina(double lng, double lat) {
        return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271;
    }

    /** 将经纬度数值四舍五入保留 6 位小数（地面精度约 0.1 米） */
    private static double round6(double value) {
        return Math.round(value * 1_000_000.0) / 1_000_000.0;
    }
}
