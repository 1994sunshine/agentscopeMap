// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.common;

import lombok.Getter;

/**
 * 统一业务错误码枚举（对应 REST 异常响应及 SSE {@code error} 事件中的 {@code code} 字段）。
 */
@Getter
public enum ErrorCode {
    BAD_REQUEST("BAD_REQUEST", 400, "请求参数不合法"),
    UNAUTHORIZED("UNAUTHORIZED", 401, "请先登录或登录已过期"),
    INVALID_CREDENTIALS("INVALID_CREDENTIALS", 401, "用户名或密码错误"),
    ACCESS_DENIED("ACCESS_DENIED", 403, "无权访问该资源"),
    NOT_FOUND("NOT_FOUND", 404, "资源不存在"),
    SESSION_NOT_FOUND("SESSION_NOT_FOUND", 404, "会话不存在"),
    ARTIFACT_NOT_FOUND("ARTIFACT_NOT_FOUND", 404, "地图产物已过期或不存在"),
    MEMORY_NOT_FOUND("MEMORY_NOT_FOUND", 404, "记忆记录不存在"),
    SESSION_TURN_LIMIT_EXCEEDED("SESSION_TURN_LIMIT_EXCEEDED", 400, "当前会话已达单会话轮次上限，请新建会话继续"),
    SESSION_BUSY("SESSION_BUSY", 409, "当前会话正在运行中，请等待完成或中止后再操作"),
    USER_ALREADY_EXISTS("USER_ALREADY_EXISTS", 409, "该用户名已被注册"),
    RATE_LIMITED("RATE_LIMITED", 429, "请求过于频繁，请稍后再试"),
    AMAP_API_ERROR("AMAP_API_ERROR", 502, "高德地图服务调用失败"),
    AMAP_TIMEOUT("AMAP_TIMEOUT", 504, "高德地图服务请求超时"),
    LLM_NOT_CONFIGURED("LLM_NOT_CONFIGURED", 500, "大模型 API Key 尚未配置"),
    AGENT_EXECUTION_ERROR("AGENT_EXECUTION_ERROR", 500, "智能体执行失败"),
    INTERNAL_ERROR("INTERNAL_ERROR", 500, "系统内部错误");

    private final String code;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(String code, int httpStatus, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }
}
