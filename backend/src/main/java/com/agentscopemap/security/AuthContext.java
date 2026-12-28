// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.security;

import cn.dev33.satoken.stp.StpUtil;

/**
 * 当前登录用户上下文工具类。
 * 注意：Sa-Token 依赖当前 HTTP 请求线程上下文，因此在派发异步虚拟线程前必须先在 Controller/HTTP 线程中提取 {@code userId}。
 */
public final class AuthContext {

    private AuthContext() {
    }

    /** 获取当前已认证用户的唯一 ID（未登录时抛出 NotLoginException） */
    public static Long currentUserId() {
        return StpUtil.getLoginIdAsLong();
    }
}
