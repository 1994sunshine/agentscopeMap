// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { createAsyncThunk, createSlice, type PayloadAction } from '@reduxjs/toolkit';
import * as sessionApi from '@/apis/session';
import type { ChatMessage } from '@/types/chat';
import type {
  DoneEventData,
  MapActionEventData,
  ToolResultEventData,
  ToolStartEventData,
} from '@/types/sse';

/** 对话流状态切片 */
interface ChatState {
  /** 按 sessionId 缓存的对话消息列表 */
  messagesBySession: Record<string, ChatMessage[]>;
  loadingHistory: boolean;
  /** 是否正处于 SSE 流式生成中 */
  isStreaming: boolean;
  /** 当前正在流式输出的会话 ID */
  activeSessionId: string | null;
  /** 当前正在流式追加内容的助手消息 ID */
  activeAssistantMessageId: string | null;
  error: string | null;
}

const initialState: ChatState = {
  messagesBySession: {},
  loadingHistory: false,
  isStreaming: false,
  activeSessionId: null,
  activeAssistantMessageId: null,
  error: null,
};

/** 异步加载指定会话的历史消息及关联的地图动作快照 */
export const fetchSessionMessages = createAsyncThunk(
  'chat/fetchSessionMessages',
  async (sessionId: string) => {
    const messages = await sessionApi.getSessionMessages(sessionId);
    return { sessionId, messages };
  }
);

/** 在指定会话消息列表中定位目标助手消息（供各流式事件增量更新） */
function findAssistantMessage(
  state: ChatState,
  sessionId: string,
  messageId: string
): ChatMessage | undefined {
  const list = state.messagesBySession[sessionId];
  if (!list) return undefined;
  return list.find((m) => m.id === messageId);
}

const chatSlice = createSlice({
  name: 'chat',
  initialState,
  reducers: {
    /** 开启新一轮流式对话（插入用户消息与占位助手消息） */
    startTurnMessages(
      state,
      action: PayloadAction<{
        sessionId: string;
        userMessage?: ChatMessage;
        assistantMessage: ChatMessage;
      }>
    ) {
      const { sessionId, userMessage, assistantMessage } = action.payload;
      if (!state.messagesBySession[sessionId]) {
        state.messagesBySession[sessionId] = [];
      }
      if (userMessage) {
        state.messagesBySession[sessionId].push(userMessage);
      }
      state.messagesBySession[sessionId].push(assistantMessage);
      state.isStreaming = true;
      state.activeSessionId = sessionId;
      state.activeAssistantMessageId = assistantMessage.id;
      state.error = null;
    },

    /** 追加深度思考（thinking）增量文本 */
    appendThinkingDelta(
      state,
      action: PayloadAction<{ sessionId: string; messageId: string; delta: string }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (msg) {
        msg.thinking = (msg.thinking || '') + action.payload.delta;
      }
    },

    /** 追加正文（text_delta）增量文本 */
    appendTextDelta(
      state,
      action: PayloadAction<{ sessionId: string; messageId: string; delta: string }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (msg) {
        msg.content += action.payload.delta;
      }
    },

    /** 记录工具开始执行（tool_start）并登记开始时间戳用于计算耗时 */
    recordToolStart(
      state,
      action: PayloadAction<{
        sessionId: string;
        messageId: string;
        tool: ToolStartEventData;
      }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (!msg) return;
      const { tool } = action.payload;
      const existing = msg.toolCalls.find((t) => t.toolCallId === tool.toolCallId);
      if (existing) {
        existing.status = 'running';
        existing.args = tool.args || existing.args;
      } else {
        msg.toolCalls.push({
          toolCallId: tool.toolCallId,
          toolName: tool.toolName,
          displayName: tool.displayName || tool.toolName,
          args: tool.args,
          status: 'running',
          startedAt: Date.now(),
        });
      }
    },

    /** 回填工具执行结果（tool_result），兼容仅传 toolName 匹配的场景 */
    recordToolResult(
      state,
      action: PayloadAction<{
        sessionId: string;
        messageId: string;
        result: ToolResultEventData;
      }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (!msg) return;
      const { result } = action.payload;
      const existing = msg.toolCalls.find(
        (t) =>
          t.toolCallId === result.toolCallId ||
          (!result.toolCallId && t.toolName === result.toolName && t.status === 'running')
      );
      if (existing) {
        existing.status = result.success ? 'success' : 'error';
        existing.summary = result.summary;
        existing.data = result.data;
        existing.durationMs =
          typeof result.durationMs === 'number'
            ? result.durationMs
            : existing.startedAt
            ? Date.now() - existing.startedAt
            : undefined;
      } else {
        msg.toolCalls.push({
          toolCallId: result.toolCallId || `tool-${Date.now()}`,
          toolName: result.toolName,
          displayName: result.displayName || result.toolName,
          status: result.success ? 'success' : 'error',
          summary: result.summary,
          durationMs: result.durationMs,
          data: result.data,
        });
      }
    },

    /** 将本轮触发的地图指令记录到消息对象上，供历史重放使用 */
    recordMapAction(
      state,
      action: PayloadAction<{
        sessionId: string;
        messageId: string;
        mapAction: MapActionEventData;
      }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (msg) {
        msg.mapActions.push(action.payload.mapAction);
      }
    },

    /** 正常结束本轮 SSE 流（done）并写入 Token 统计 */
    finishStream(
      state,
      action: PayloadAction<{
        sessionId: string;
        messageId: string;
        done?: DoneEventData;
      }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (msg) {
        msg.isStreaming = false;
        if (action.payload.done?.usage) {
          msg.tokenUsage = action.payload.done.usage;
        }
      }
      state.isStreaming = false;
      state.activeAssistantMessageId = null;
    },

    /** 异常中止本轮 SSE 流（error）并在消息卡片展示错误提示 */
    failStream(
      state,
      action: PayloadAction<{
        sessionId: string;
        messageId: string;
        error: string;
      }>
    ) {
      const msg = findAssistantMessage(state, action.payload.sessionId, action.payload.messageId);
      if (msg) {
        msg.isStreaming = false;
        msg.error = action.payload.error;
      }
      state.isStreaming = false;
      state.activeAssistantMessageId = null;
      state.error = action.payload.error;
    },

    /** 初始化新建空会话的消息缓存，避免新建会话后触发多余的历史拉取并产生竞态覆盖 */
    initEmptySessionMessages(state, action: PayloadAction<string>) {
      if (state.messagesBySession[action.payload] === undefined) {
        state.messagesBySession[action.payload] = [];
      }
    },

    clearSessionMessages(state, action: PayloadAction<string>) {
      delete state.messagesBySession[action.payload];
    },
    /** 登出或切换账号时清空全部消息缓存与流式状态 */
    resetChatState() {
      return initialState;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchSessionMessages.pending, (state) => {
        state.loadingHistory = true;
        state.error = null;
      })
      .addCase(fetchSessionMessages.fulfilled, (state, action) => {
        state.loadingHistory = false;
        const { sessionId, messages } = action.payload;
        const existing = state.messagesBySession[sessionId];
        // 防竞态守卫：若该会话当前正处于流式生成中，或本地已有首轮消息而接口返回空数组，禁止覆盖本地消息
        if (
          (state.isStreaming && state.activeSessionId === sessionId) ||
          (existing && existing.length > 0 && messages.length === 0)
        ) {
          return;
        }
        state.messagesBySession[sessionId] = messages;
      })
      .addCase(fetchSessionMessages.rejected, (state, action) => {
        state.loadingHistory = false;
        state.error = action.error.message || '加载历史消息失败';
      });
  },
});

export const {
  startTurnMessages,
  appendThinkingDelta,
  appendTextDelta,
  recordToolStart,
  recordToolResult,
  recordMapAction,
  finishStream,
  failStream,
  initEmptySessionMessages,
  clearSessionMessages,
  resetChatState,
} = chatSlice.actions;

export default chatSlice.reducer;
