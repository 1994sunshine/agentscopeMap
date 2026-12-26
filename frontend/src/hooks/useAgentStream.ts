// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { useCallback, useEffect, useRef } from 'react';
import { cancelChat, streamChat, type SseCallbacks } from '@/apis/chat';
import { useAppDispatch, useAppSelector } from '@/store';
import {
  appendTextDelta,
  appendThinkingDelta,
  failStream,
  finishStream,
  initEmptySessionMessages,
  recordMapAction,
  recordToolResult,
  recordToolStart,
  startTurnMessages,
} from '@/store/slices/chatSlice';
import {
  createNewSession,
  updateSessionStatus,
  updateSessionTitle,
} from '@/store/slices/sessionSlice';
import { mergeOverlayStats } from '@/store/slices/mapSlice';
import type { ChatMessage } from '@/types/chat';
import { collectMapContext } from '@/utils/geoHelper';
import { executeMapAction } from '@/utils/mapActionExecutor';
import { mapRegistry } from '@/utils/mapRegistry';

/** 生成前端本地临时消息 ID */
function genId(prefix: string): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

/**
 * 智能体 SSE 流式通信核心 Hook：
 * - 发送前自动采集 MapLibre 实时 mapContext（视口、可编辑图层及当前覆盖物摘要）并透传可选 skillName
 * - 使用 requestAnimationFrame 合并高频 thinking/text_delta 分片，避免地图卡顿
 * - 统一调度 SSE 事件、实时执行 map_action、完成后触发上下文指标刷新，并支持 AbortController 与 /cancel 中断
 */
export function useAgentStream() {
  const dispatch = useAppDispatch();
  const currentSessionId = useAppSelector((s) => s.session.currentSessionId);
  const messagesBySession = useAppSelector((s) => s.chat.messagesBySession);
  const isStreaming = useAppSelector((s) => s.chat.isStreaming);
  const activeSessionId = useAppSelector((s) => s.chat.activeSessionId);
  const activeAssistantMessageId = useAppSelector((s) => s.chat.activeAssistantMessageId);

  /** 当前活跃流式请求的 AbortController，用于点击“停止生成”时即时断流 */
  const abortControllerRef = useRef<AbortController | null>(null);
  /** 当前流式写入目标的会话与助手消息元数据 */
  const activeMetaRef = useRef<{ sessionId: string; messageId: string } | null>(null);

  // 使用 rAF 节流合并高频文本/思考分片，降低每秒 Redux 派发次数以保障地图帧率
  const textBufferRef = useRef('');
  const thinkingBufferRef = useRef('');
  const flushRafRef = useRef<number | null>(null);

  /** 立即将缓冲区内积攒的 thinking/text_delta 分片刷新写入 Redux */
  const flushBuffers = useCallback(() => {
    if (flushRafRef.current !== null) {
      cancelAnimationFrame(flushRafRef.current);
      flushRafRef.current = null;
    }
    const meta = activeMetaRef.current;
    if (!meta) {
      textBufferRef.current = '';
      thinkingBufferRef.current = '';
      return;
    }
    if (thinkingBufferRef.current) {
      const delta = thinkingBufferRef.current;
      thinkingBufferRef.current = '';
      dispatch(
        appendThinkingDelta({ sessionId: meta.sessionId, messageId: meta.messageId, delta })
      );
    }
    if (textBufferRef.current) {
      const delta = textBufferRef.current;
      textBufferRef.current = '';
      dispatch(appendTextDelta({ sessionId: meta.sessionId, messageId: meta.messageId, delta }));
    }
  }, [dispatch]);

  /** 预约下一渲染帧批量刷新流式文本分片 */
  const scheduleFlush = useCallback(() => {
    if (flushRafRef.current !== null) return;
    flushRafRef.current = requestAnimationFrame(() => {
      flushRafRef.current = null;
      flushBuffers();
    });
  }, [flushBuffers]);

  // 组件卸载（如 401 被动登出切回登录页）时立即中止活跃 SSE 连接并清空 rAF 缓冲，杜绝跨账号状态泄漏
  useEffect(() => {
    return () => {
      if (abortControllerRef.current) {
        abortControllerRef.current.abort();
        abortControllerRef.current = null;
      }
      if (flushRafRef.current !== null) {
        cancelAnimationFrame(flushRafRef.current);
        flushRafRef.current = null;
      }
      textBufferRef.current = '';
      thinkingBufferRef.current = '';
      activeMetaRef.current = null;
    };
  }, []);

  /** 构造绑定到指定会话/助手消息的 SSE 事件处理器（所有回调均校验 AbortSignal，防止中止后写入脏数据） */
  const buildSseCallbacks = useCallback(
    (
      sessionId: string,
      assistantMessageId: string,
      signal: AbortSignal,
      onTurnComplete?: (sid: string) => void
    ): SseCallbacks => {
      let finished = false;

      return {
        onThinking(data) {
          if (signal.aborted) return;
          thinkingBufferRef.current += data.delta;
          scheduleFlush();
        },
        onTextDelta(data) {
          if (signal.aborted) return;
          textBufferRef.current += data.delta;
          scheduleFlush();
        },
        onToolStart(data) {
          if (signal.aborted) return;
          flushBuffers();
          dispatch(recordToolStart({ sessionId, messageId: assistantMessageId, tool: data }));
        },
        onToolResult(data) {
          if (signal.aborted) return;
          flushBuffers();
          dispatch(recordToolResult({ sessionId, messageId: assistantMessageId, result: data }));
        },
        onMapAction(data) {
          if (signal.aborted) return;
          dispatch(recordMapAction({ sessionId, messageId: assistantMessageId, mapAction: data }));
          void executeMapAction(mapRegistry.getMap(), data).then((res) => {
            if (!signal.aborted && res.overlayStats) {
              dispatch(mergeOverlayStats(res.overlayStats));
            }
          });
        },
        onDone(data) {
          if (signal.aborted) return;
          finished = true;
          flushBuffers();
          dispatch(finishStream({ sessionId, messageId: assistantMessageId, done: data }));
          dispatch(updateSessionStatus({ sessionId, status: 'IDLE' }));
          onTurnComplete?.(sessionId);
        },
        onError(data) {
          if (signal.aborted) return;
          finished = true;
          flushBuffers();
          dispatch(
            failStream({
              sessionId,
              messageId: assistantMessageId,
              error: data.code ? `[${data.code}] ${data.message}` : data.message,
            })
          );
          dispatch(updateSessionStatus({ sessionId, status: 'IDLE' }));
        },
        onClose() {
          if (signal.aborted || finished) return;
          flushBuffers();
          dispatch(finishStream({ sessionId, messageId: assistantMessageId }));
          dispatch(updateSessionStatus({ sessionId, status: 'IDLE' }));
        },
      };
    },
    [dispatch, flushBuffers, scheduleFlush]
  );

  /** 发送用户消息：自动建会话（若为空）-> 采集实时 mapContext -> 开启 POST /chat/stream 流 */
  const sendMessage = useCallback(
    async (
      rawText: string,
      options?: { skillName?: string | null; onTurnComplete?: (sessionId: string) => void }
    ) => {
      const message = rawText.trim();
      if (!message || isStreaming) return;

      let targetSessionId = currentSessionId;
      if (!targetSessionId) {
        const title = message.slice(0, 24);
        const created = await dispatch(createNewSession(title)).unwrap();
        targetSessionId = created.sessionId;
        dispatch(initEmptySessionMessages(targetSessionId));
      } else {
        const existingMsgs = messagesBySession[targetSessionId] || [];
        if (existingMsgs.length === 0) {
          dispatch(updateSessionTitle({ sessionId: targetSessionId, title: message.slice(0, 24) }));
        }
      }

      const now = new Date().toISOString();
      const userMsg: ChatMessage = {
        id: genId('user'),
        sessionId: targetSessionId,
        role: 'user',
        content: message,
        toolCalls: [],
        mapActions: [],
        createdAt: now,
      };
      const assistantMsg: ChatMessage = {
        id: genId('assistant'),
        sessionId: targetSessionId,
        role: 'assistant',
        content: '',
        thinking: '',
        toolCalls: [],
        mapActions: [],
        isStreaming: true,
        createdAt: now,
      };

      dispatch(
        startTurnMessages({
          sessionId: targetSessionId,
          userMessage: userMsg,
          assistantMessage: assistantMsg,
        })
      );
      dispatch(updateSessionStatus({ sessionId: targetSessionId, status: 'RUNNING' }));

      const controller = new AbortController();
      abortControllerRef.current = controller;
      activeMetaRef.current = { sessionId: targetSessionId, messageId: assistantMsg.id };

      const mapContext = collectMapContext(mapRegistry.getMap());
      const callbacks = buildSseCallbacks(
        targetSessionId,
        assistantMsg.id,
        controller.signal,
        options?.onTurnComplete
      );

      await streamChat(
        {
          sessionId: targetSessionId,
          message,
          mapContext,
          ...(options?.skillName ? { skillName: options.skillName } : {}),
        },
        callbacks,
        controller.signal
      );

      if (abortControllerRef.current === controller) {
        abortControllerRef.current = null;
      }
    },
    [buildSseCallbacks, currentSessionId, dispatch, isStreaming, messagesBySession]
  );

  /** 主动停止生成：前端 AbortController 立即断流，同时调用后端 /cancel 释放后台任务 */
  const stopStreaming = useCallback(async () => {
    const controller = abortControllerRef.current;
    if (controller) {
      controller.abort();
      abortControllerRef.current = null;
    }

    flushBuffers();

    const targetSessionId = activeMetaRef.current?.sessionId || activeSessionId;
    const targetMsgId = activeMetaRef.current?.messageId || activeAssistantMessageId;

    if (targetSessionId && targetMsgId) {
      dispatch(finishStream({ sessionId: targetSessionId, messageId: targetMsgId }));
      dispatch(updateSessionStatus({ sessionId: targetSessionId, status: 'IDLE' }));
    }

    if (targetSessionId) {
      try {
        await cancelChat(targetSessionId);
      } catch {
        // 流已关闭时忽略取消接口网络异常
      }
    }
  }, [activeAssistantMessageId, activeSessionId, dispatch, flushBuffers]);

  return {
    isStreaming,
    sendMessage,
    stopStreaming,
  };
}
