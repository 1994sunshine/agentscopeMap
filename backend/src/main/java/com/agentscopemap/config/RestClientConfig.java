// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 外部 HTTP 客户端配置（基于 JDK 21 {@link HttpClient} + Spring {@link RestClient}），
 * 为高德 REST API 配置独立的连接超时与读取超时，杜绝连接泄漏。
 */
@Configuration
public class RestClientConfig {

    /** 构建高德地图专用 {@link RestClient}，绑定独立连接/读取超时与统一 Base URL */
    @Bean("amapRestClient")
    public RestClient amapRestClient(AmapProperties props) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(props.getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(props.getReadTimeoutMs()));
        String base = props.getBaseUrl().endsWith("/") ? props.getBaseUrl() : props.getBaseUrl() + "/";
        return RestClient.builder()
                .baseUrl(base)
                .requestFactory(factory)
                .build();
    }
}
