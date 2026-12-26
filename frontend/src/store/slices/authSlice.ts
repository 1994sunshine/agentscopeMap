// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { createAsyncThunk, createSlice } from '@reduxjs/toolkit';
import * as authApi from '@/apis/auth';
import type { LoginRequest, RegisterRequest, UserProfile } from '@/types/auth';
import { clearAuthToken, getAuthToken, setAuthToken } from '@/utils/authStorage';
import { clearAiMapOverlays } from '@/utils/mapActionExecutor';
import { mapRegistry } from '@/utils/mapRegistry';
import { resetSessions } from './sessionSlice';
import { resetChatState } from './chatSlice';
import { resetOverlayStats } from './mapSlice';

/** 多用户认证状态切片 */
interface AuthState {
  /** 当前有效的 JWT Token（初始化时从 localStorage 同步读取） */
  token: string | null;
  /** 当前已认证用户信息 */
  user: UserProfile | null;
  /** 启动态身份校验（bootstrapAuth）是否已完成 */
  initialized: boolean;
  /** 登录/注册/退出请求加载状态 */
  authLoading: boolean;
  /** 最近一次登录或注册失败的提示文案 */
  error: string | null;
}

const initialState: AuthState = {
  token: getAuthToken(),
  user: null,
  initialized: false,
  authLoading: false,
  error: null,
};

/**
 * 应用启动引导鉴权：
 * 若本地存在 Token，则调用 GET /api/v1/auth/me 校验有效性并恢复用户档案；
 * 若无 Token 或校验失败，则清理残留凭证并进入登录页。
 */
export const bootstrapAuth = createAsyncThunk('auth/bootstrapAuth', async () => {
  const token = getAuthToken();
  if (!token) {
    return { token: null, user: null };
  }
  try {
    const user = await authApi.getCurrentUser();
    return { token, user };
  } catch {
    clearAuthToken();
    return { token: null, user: null };
  }
});

/** 账号密码登录：成功后持久化 JWT 并重置旧账号的会话/消息残留状态 */
export const loginUser = createAsyncThunk(
  'auth/loginUser',
  async (payload: LoginRequest, { dispatch }) => {
    const res = await authApi.login(payload);
    setAuthToken(res.token);
    dispatch(resetSessions());
    dispatch(resetChatState());
    dispatch(resetOverlayStats());
    return res;
  }
);

/** 注册新账号：成功后自动持久化 JWT 并登录进入工作台 */
export const registerUser = createAsyncThunk(
  'auth/registerUser',
  async (payload: RegisterRequest, { dispatch }) => {
    const res = await authApi.register(payload);
    setAuthToken(res.token);
    dispatch(resetSessions());
    dispatch(resetChatState());
    dispatch(resetOverlayStats());
    return res;
  }
);

/**
 * 主动退出登录：
 * 尽力通知后端 /api/v1/auth/logout，随后彻底清空本地 Token、会话列表、消息缓存及地图叠加层，
 * 确保切换账号时绝不串台泄漏上一用户的 UI 数据。
 */
export const logoutUser = createAsyncThunk('auth/logoutUser', async (_, { dispatch }) => {
  try {
    if (getAuthToken()) {
      await authApi.logout();
    }
  } catch {
    // Token 过期或网络异常时仍需保证前端本地登出成功
  } finally {
    clearAuthToken();
    clearAiMapOverlays(mapRegistry.getMap());
    dispatch(resetSessions());
    dispatch(resetChatState());
    dispatch(resetOverlayStats());
  }
});

const authSlice = createSlice({
  name: 'auth',
  initialState,
  reducers: {
    /** 被动失效清理（由全局 401 回调触发），立即回到未认证状态 */
    clearAuth(state) {
      state.token = null;
      state.user = null;
      state.initialized = true;
      state.authLoading = false;
      state.error = '登录状态已失效，请重新登录';
    },
    /** 清除登录/注册表单错误提示（如切换 Tab 时调用） */
    clearAuthError(state) {
      state.error = null;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(bootstrapAuth.fulfilled, (state, action) => {
        state.token = action.payload.token;
        state.user = action.payload.user;
        state.initialized = true;
      })
      .addCase(bootstrapAuth.rejected, (state) => {
        state.token = null;
        state.user = null;
        state.initialized = true;
      })
      .addCase(loginUser.pending, (state) => {
        state.authLoading = true;
        state.error = null;
      })
      .addCase(loginUser.fulfilled, (state, action) => {
        state.authLoading = false;
        state.token = action.payload.token;
        state.user = action.payload.user;
        state.initialized = true;
        state.error = null;
      })
      .addCase(loginUser.rejected, (state, action) => {
        state.authLoading = false;
        state.error = action.error.message || '登录失败，请检查用户名与密码';
      })
      .addCase(registerUser.pending, (state) => {
        state.authLoading = true;
        state.error = null;
      })
      .addCase(registerUser.fulfilled, (state, action) => {
        state.authLoading = false;
        state.token = action.payload.token;
        state.user = action.payload.user;
        state.initialized = true;
        state.error = null;
      })
      .addCase(registerUser.rejected, (state, action) => {
        state.authLoading = false;
        state.error = action.error.message || '注册失败，请检查填写信息';
      })
      .addCase(logoutUser.pending, (state) => {
        state.authLoading = true;
      })
      .addCase(logoutUser.fulfilled, (state) => {
        state.authLoading = false;
        state.token = null;
        state.user = null;
        state.error = null;
      })
      .addCase(logoutUser.rejected, (state) => {
        state.authLoading = false;
        state.token = null;
        state.user = null;
      });
  },
});

export const { clearAuth, clearAuthError } = authSlice.actions;
export default authSlice.reducer;
