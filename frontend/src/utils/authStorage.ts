// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

/** 本地持久化存储 JWT Token 的键名 */
export const AUTH_TOKEN_STORAGE_KEY = 'agentscopemap_auth_token';

type UnauthorizedHandler = () => void;

/** 全局 401 未授权回调（由应用启动入口注册，避免 apis 层直接依赖 Redux store 造成循环引用） */
let unauthorizedHandler: UnauthorizedHandler | null = null;

/** 安全读取本地保存的 JWT Token */
export function getAuthToken(): string | null {
  try {
    const raw = window.localStorage.getItem(AUTH_TOKEN_STORAGE_KEY);
    return raw && raw.trim() ? raw.trim() : null;
  } catch {
    return null;
  }
}

/** 安全写入 JWT Token 至 localStorage */
export function setAuthToken(token: string): void {
  try {
    window.localStorage.setItem(AUTH_TOKEN_STORAGE_KEY, token.trim());
  } catch {
    // 忽略隐私模式或配额受限导致的写入异常
  }
}

/** 清除本地持久化的 JWT Token */
export function clearAuthToken(): void {
  try {
    window.localStorage.removeItem(AUTH_TOKEN_STORAGE_KEY);
  } catch {
    // 忽略存储访问异常
  }
}

/** 注册全局 401 失效处理器（用于在 Token 过期时统一清空用户/会话/地图状态并回到登录页） */
export function registerUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  unauthorizedHandler = handler;
}

/** 触发全局 401 失效处理：清理本地 Token 并通知上层重置状态 */
export function notifyUnauthorized(): void {
  clearAuthToken();
  unauthorizedHandler?.();
}
