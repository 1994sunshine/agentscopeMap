// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 高德地图 REST API 配置属性（前缀 {@code amap.*}），密钥通过环境变量注入，严禁明文硬编码。
 */
@Data
@Component
@ConfigurationProperties(prefix = "amap")
public class AmapProperties {
    /** 高德 Web 服务 API Key */
    private String apiKey = "";
    /** 高德 REST 接口根地址 */
    private String baseUrl = "https://restapi.amap.com/";
    /** 高德调用来源标识 */
    private String source = "ts_mcp";
    /** 是否将高德 GCJ-02 坐标自动转换为 WGS84 供 MapLibre 标准底图渲染 */
    private boolean coordConvertToWgs84 = true;
    /** HTTP 连接超时时间（毫秒） */
    private int connectTimeoutMs = 5000;
    /** HTTP 读取超时时间（毫秒） */
    private int readTimeoutMs = 15000;
}
