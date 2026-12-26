// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import axios from 'axios';
import { getAuthToken, notifyUnauthorized } from '@/utils/authStorage';

/** 后端 API 基础前缀（去除末尾斜杠，开发环境默认经 Vite 代理 /api） */
export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '');

/** 判断是否为登录/注册公开接口（此类接口返回 401 属于凭证校验失败，不应触发全局登出重定向） */
function isPublicAuthUrl(url?: string): boolean {
  if (!url) return false;
  return url.includes('/auth/login') || url.includes('/auth/register');
}

/** 全局 Axios HTTP 客户端实例 */
const request = axios.create({
  baseURL: API_BASE_URL,
  timeout: 30000,
  headers: {
    'Content-Type': 'application/json',
  },
});

/** 请求拦截器：自动从本地存储读取 JWT 并注入 Authorization: Bearer 请求头 */
request.interceptors.request.use((config) => {
  const token = getAuthToken();
  if (token) {
    config.headers = config.headers || {};
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

/**
 * 统一响应解包与错误拦截器：
 * - 兼容后端常见封装结构（{ code, data, message } / { success, data }）与直接返回 DTO 的场景
 * - 401 未认证时自动清理本地 Token 并触发全局登出回调
 * - 403 / 429 透传后端清晰提示文案
 */
request.interceptors.response.use(
  (response) => {
    const body = response.data;
    if (body && typeof body === 'object' && !Array.isArray(body)) {
      const hasEnvelopeCode = 'code' in body && 'data' in body;
      const hasEnvelopeSuccess = 'success' in body && 'data' in body;
      if (hasEnvelopeCode) {
        const code = Number(body.code);
        if (code !== 0 && code !== 200) {
          return Promise.reject(
            new Error(body.message || body.msg || `请求失败 (code: ${body.code})`)
          );
        }
        return body.data;
      }
      if (hasEnvelopeSuccess) {
        if (body.success === false) {
          return Promise.reject(new Error(body.message || body.msg || '请求失败'));
        }
        return body.data;
      }
    }
    return body;
  },
  (error) => {
    if (axios.isCancel(error)) {
      return Promise.reject(error);
    }

    const status = error?.response?.status as number | undefined;
    const reqUrl = error?.config?.url as string | undefined;
    const serverMsg =
      error?.response?.data?.message ||
      error?.response?.data?.error ||
      error?.message ||
      '网络请求异常，请检查后端服务是否启动';

    if (status === 401 && !isPublicAuthUrl(reqUrl)) {
      notifyUnauthorized();
      return Promise.reject(new Error(serverMsg || '登录状态已失效，请重新登录'));
    }

    if (status === 429) {
      return Promise.reject(new Error(serverMsg || '请求过于频繁，请稍后再试'));
    }

    if (status === 403) {
      return Promise.reject(new Error(serverMsg || '无权访问该资源'));
    }

    return Promise.reject(new Error(serverMsg));
  }
);

export default request;
