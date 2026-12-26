// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

/** 当前登录用户档案信息 */
export interface UserProfile {
  id: number;
  username: string;
  nickname?: string | null;
  email?: string | null;
  createdAt?: string;
}

/** 账号密码登录请求体（POST /api/v1/auth/login） */
export interface LoginRequest {
  username: string;
  password: string;
}

/** 注册新账号请求体（POST /api/v1/auth/register） */
export interface RegisterRequest {
  username: string;
  password: string;
  nickname?: string;
  email?: string;
}

/** 登录与注册成功后的统一认证响应体 */
export interface AuthResponse {
  token: string;
  tokenType: string;
  expiresIn: number;
  user: UserProfile;
}

/** 退出登录响应体（POST /api/v1/auth/logout） */
export interface LogoutResponse {
  loggedOut: boolean;
}
