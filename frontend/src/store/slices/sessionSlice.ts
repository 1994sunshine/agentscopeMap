// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { createAsyncThunk, createSlice, type PayloadAction } from '@reduxjs/toolkit';
import * as sessionApi from '@/apis/session';
import type { ChatSession, SessionStatus } from '@/types/chat';

/** 会话管理状态切片 */
interface SessionState {
  /** 历史会话列表（按更新时间倒序） */
  sessions: ChatSession[];
  /** 当前选中的会话 ID */
  currentSessionId: string | null;
  loadingList: boolean;
  creating: boolean;
  error: string | null;
}

const initialState: SessionState = {
  sessions: [],
  currentSessionId: null,
  loadingList: false,
  creating: false,
  error: null,
};

/** 异步拉取历史会话列表 */
export const fetchSessions = createAsyncThunk('session/fetchSessions', async () => {
  return sessionApi.listSessions(1, 50);
});

/** 异步创建新会话并自动切换为当前会话 */
export const createNewSession = createAsyncThunk(
  'session/createNewSession',
  async (title?: string) => {
    return sessionApi.createSession(title);
  }
);

/** 异步删除指定会话 */
export const removeSession = createAsyncThunk(
  'session/removeSession',
  async (sessionId: string) => {
    await sessionApi.deleteSession(sessionId);
    return sessionId;
  }
);

const sessionSlice = createSlice({
  name: 'session',
  initialState,
  reducers: {
    setCurrentSessionId(state, action: PayloadAction<string | null>) {
      state.currentSessionId = action.payload;
    },
    upsertSession(state, action: PayloadAction<ChatSession>) {
      const idx = state.sessions.findIndex((s) => s.sessionId === action.payload.sessionId);
      if (idx >= 0) {
        state.sessions[idx] = { ...state.sessions[idx], ...action.payload };
      } else {
        state.sessions.unshift(action.payload);
      }
    },
    updateSessionTitle(state, action: PayloadAction<{ sessionId: string; title: string }>) {
      const target = state.sessions.find((s) => s.sessionId === action.payload.sessionId);
      if (target) {
        target.title = action.payload.title;
        target.updatedAt = new Date().toISOString();
      }
    },
    updateSessionStatus(
      state,
      action: PayloadAction<{ sessionId: string; status: SessionStatus }>
    ) {
      const target = state.sessions.find((s) => s.sessionId === action.payload.sessionId);
      if (target) {
        target.status = action.payload.status;
        target.updatedAt = new Date().toISOString();
      }
    },
    /** 登出或切换账号时清空会话状态，防止跨用户 UI 残留 */
    resetSessions() {
      return initialState;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchSessions.pending, (state) => {
        state.loadingList = true;
        state.error = null;
      })
      .addCase(fetchSessions.fulfilled, (state, action) => {
        state.loadingList = false;
        state.sessions = action.payload;
        if (!state.currentSessionId && action.payload.length > 0) {
          state.currentSessionId = action.payload[0].sessionId;
        }
      })
      .addCase(fetchSessions.rejected, (state, action) => {
        state.loadingList = false;
        state.error = action.error.message || '加载会话列表失败';
      })
      .addCase(createNewSession.pending, (state) => {
        state.creating = true;
      })
      .addCase(createNewSession.fulfilled, (state, action) => {
        state.creating = false;
        state.sessions = [
          action.payload,
          ...state.sessions.filter((s) => s.sessionId !== action.payload.sessionId),
        ];
        state.currentSessionId = action.payload.sessionId;
      })
      .addCase(createNewSession.rejected, (state, action) => {
        state.creating = false;
        state.error = action.error.message || '创建会话失败';
      })
      .addCase(removeSession.fulfilled, (state, action) => {
        state.sessions = state.sessions.filter((s) => s.sessionId !== action.payload);
        if (state.currentSessionId === action.payload) {
          state.currentSessionId = state.sessions[0]?.sessionId || null;
        }
      });
  },
});

export const {
  setCurrentSessionId,
  upsertSession,
  updateSessionTitle,
  updateSessionStatus,
  resetSessions,
} = sessionSlice.actions;

export default sessionSlice.reducer;
