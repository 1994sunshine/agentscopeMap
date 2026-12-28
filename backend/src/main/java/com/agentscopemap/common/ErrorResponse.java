// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.common;

import java.time.OffsetDateTime;

/**
 * 统一 REST 接口错误响应体（供 {@link GlobalExceptionHandler} 输出标准化错误码、提示信息与时间戳）。
 */
public record ErrorResponse(String code, String message, OffsetDateTime timestamp) {

    /** 构造携带当前时间戳的错误响应 */
    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(code, message, OffsetDateTime.now());
    }
}
