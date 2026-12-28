// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

/**
 * Spring MVC 跨域（CORS）、异步 SSE 超时及 Sa-Token 鉴权拦截器配置。
 * 拦截器会保护 {@code /api/v1/**}，同时放行登录注册、健康检查、Swagger 文档，
 * 以及 CORS {@code OPTIONS} 预检和 {@code SseEmitter} 完成时的 {@link DispatcherType#ASYNC} 二次派发。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:8080}")
    private String allowedOrigins;

    @Value("${app.sse.timeout-ms:300000}")
    private long asyncTimeoutMs;

    /** 配置 {@code /api/**} 跨域白名单、允许方法及 {@code Authorization} 请求/响应头 */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        registry.addMapping("/api/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Accept", "Cache-Control", "X-Requested-With")
                .exposedHeaders("Authorization")
                .allowCredentials(true)
                .maxAge(3600);
    }

    /** 注册 Sa-Token 登录校验拦截器，保护业务 API 并放行登录注册、健康检查、Swagger 与异步派发 */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
                    /** 前置鉴权：放行 OPTIONS 预检与 ASYNC 二次派发，其余路径强制校验登录态 */
                    @Override
                    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                        // 放行 CORS 预检请求与 SseEmitter 异步完成时的 ASYNC 派发
                        if (DispatcherType.ASYNC.equals(request.getDispatcherType())
                                || HttpMethod.OPTIONS.matches(request.getMethod())) {
                            return true;
                        }
                        StpUtil.checkLogin();
                        return true;
                    }
                })
                .addPathPatterns("/api/v1/**")
                .excludePathPatterns(
                        "/api/v1/auth/login",
                        "/api/v1/auth/register",
                        "/swagger-ui/**",
                        "/v3/api-docs/**",
                        "/actuator/health",
                        "/actuator/info",
                        "/error"
                );
    }

    /** 设置 Spring MVC 异步请求默认超时时间，匹配 SSE 长连接保活周期 */
    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setDefaultTimeout(asyncTimeoutMs);
    }
}
