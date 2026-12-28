// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.common;

/**
 * 高德地图 API 调用异常（涵盖网络超时、HTTP 异常及高德业务错误码非成功状态）。
 */
public class AmapServiceException extends BusinessException {

    public AmapServiceException(String message) {
        super(ErrorCode.AMAP_API_ERROR, message);
    }

    public AmapServiceException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public AmapServiceException(ErrorCode errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
