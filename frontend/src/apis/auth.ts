// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import request from './request';
import type {
  AuthResponse,
  LoginRequest,
  LogoutResponse,
  RegisterRequest,
  UserProfile,
} from '@/types/auth';

/** 账号密码登录（POST /api/v1/auth/login） */
export async function login(payload: LoginRequest): Promise<AuthResponse> {
  return (await request.post('/v1/auth/login', payload)) as AuthResponse;
}

/** 注册新用户并直接签发 JWT（POST /api/v1/auth/register） */
export async function register(payload: RegisterRequest): Promise<AuthResponse> {
  return (await request.post('/v1/auth/register', payload)) as AuthResponse;
}

/** 获取当前已认证用户信息（GET /api/v1/auth/me） */
export async function getCurrentUser(): Promise<UserProfile> {
  return (await request.get('/v1/auth/me')) as UserProfile;
}

/** 主动退出登录（POST /api/v1/auth/logout） */
export async function logout(): Promise<LogoutResponse> {
  return (await request.post('/v1/auth/logout')) as LogoutResponse;
}
