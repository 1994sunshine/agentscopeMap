// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import { fetchEventSource, EventStreamContentType } from '@microsoft/fetch-event-source';
import request, { API_BASE_URL } from './request';
import { getAuthToken, notifyUnauthorized } from '@/utils/authStorage';
import type {
  ChatStreamRequest,
  DoneEventData,
  ErrorEventData,
  MapActionEventData,
  SseEventType,
  TextDeltaEventData,
  ThinkingEventData,
  ToolResultEventData,
  ToolStartEventData,
} from '@/types/sse';

/** 不可恢复的 SSE 流式错误，用于阻止 fetchEventSource 对 POST 对话请求做隐式重试 */
class FatalStreamError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'FatalStreamError';
  }
}

/** 标准 SSE 下行事件及连接生命周期回调集合 */
export interface SseCallbacks {
  onOpen?: () => void;
  onThinking?: (data: ThinkingEventData) => void;
  onTextDelta?: (data: TextDeltaEventData) => void;
  onToolStart?: (data: ToolStartEventData) => void;
  onToolResult?: (data: ToolResultEventData) => void;
  onMapAction?: (data: MapActionEventData) => void;
  onDone?: (data: DoneEventData) => void;
  onError?: (data: ErrorEventData) => void;
  onClose?: () => void;
}

/** 安全解析单条 SSE data 文本为 JSON，失败时返回 null */
function parseSseJson<T>(raw: string): T | null {
  if (!raw || !raw.trim()) return null;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

/** 根据 SSE event 名称分发至对应的业务回调，兼容标准命名事件与 JSON 内嵌事件类型 */
function dispatchSseEvent(eventName: string, rawData: string, callbacks: SseCallbacks) {
  if (!rawData || rawData === '[DONE]') {
    return;
  }

  const normalizedEvent = (eventName || '').trim() as SseEventType | '';
  const parsed = parseSseJson<Record<string, unknown>>(rawData);

  // 若服务端使用默认 message 事件，则从 JSON 载荷中的 event/type 字段兜底识别事件类型
  const resolvedType = (
    normalizedEvent && normalizedEvent !== ('message' as string)
      ? normalizedEvent
      : (parsed?.event as string) || (parsed?.type as string) || 'text_delta'
  ) as SseEventType;

  switch (resolvedType) {
    case 'thinking': {
      const payload = parsed
        ? (parsed as unknown as ThinkingEventData)
        : { delta: rawData };
      if (typeof payload.delta === 'string') {
        callbacks.onThinking?.(payload);
      }
      break;
    }
    case 'text_delta': {
      const payload = parsed
        ? (parsed as unknown as TextDeltaEventData)
        : { delta: rawData };
      if (typeof payload.delta === 'string') {
        callbacks.onTextDelta?.(payload);
      }
      break;
    }
    case 'tool_start': {
      if (parsed) {
        callbacks.onToolStart?.(parsed as unknown as ToolStartEventData);
      }
      break;
    }
    case 'tool_result': {
      if (parsed) {
        callbacks.onToolResult?.(parsed as unknown as ToolResultEventData);
      }
      break;
    }
    case 'map_action': {
      if (parsed) {
        callbacks.onMapAction?.(parsed as unknown as MapActionEventData);
      }
      break;
    }
    case 'done': {
      callbacks.onDone?.((parsed || {}) as unknown as DoneEventData);
      break;
    }
    case 'error': {
      const errData: ErrorEventData = parsed
        ? {
            code: typeof parsed.code === 'string' ? parsed.code : undefined,
            message:
              typeof parsed.message === 'string'
                ? parsed.message
                : '智能体执行过程中发生未知错误',
          }
        : { message: rawData };
      callbacks.onError?.(errData);
      break;
    }
    default: {
      if (parsed && typeof parsed.delta === 'string') {
        callbacks.onTextDelta?.({ delta: parsed.delta });
      }
      break;
    }
  }
}

/**
 * 建立基于 POST 的 SSE 长连接（支持携带 JSON Body 与 AbortController 主动中止）。
 * 禁用自动重试以防止智能体工具调用被重复触发。
 */
async function openPostSse(
  url: string,
  body: unknown,
  callbacks: SseCallbacks,
  signal: AbortSignal
): Promise<void> {
  const token = getAuthToken();
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: EventStreamContentType,
  };
  // SSE 请求同样自动注入 Bearer Token，保证 /api/v1/chat/stream 鉴权通过
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  try {
    await fetchEventSource(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
      signal,
      openWhenHidden: true,
      async onopen(response) {
        if (response.ok) {
          callbacks.onOpen?.();
          return;
        }
        let errText = `HTTP ${response.status} ${response.statusText}`;
        try {
          const text = await response.text();
          if (text) {
            const json = parseSseJson<{ message?: string; error?: string }>(text);
            errText = json?.message || json?.error || text.slice(0, 240);
          }
        } catch {
          // 忽略错误响应体读取异常
        }

        // Token 失效时触发全局登出并回到登录页
        if (response.status === 401) {
          notifyUnauthorized();
          throw new FatalStreamError(errText || '登录状态已失效，请重新登录');
        }
        // 触发后端限流时提示清晰文案
        if (response.status === 429) {
          throw new FatalStreamError(errText || '请求过于频繁，请稍后再试');
        }
        throw new FatalStreamError(errText);
      },
      onmessage(msg) {
        dispatchSseEvent(msg.event, msg.data, callbacks);
      },
      onclose() {
        callbacks.onClose?.();
      },
      onerror(err) {
        if (signal.aborted) {
          throw err;
        }
        // POST 对话流一律抛出 FatalStreamError 终止自动重连，避免重复执行智能体任务
        throw err instanceof FatalStreamError
          ? err
          : new FatalStreamError(err?.message || 'SSE 连接意外中断');
      },
    });
  } catch (err) {
    if (signal.aborted || (err instanceof DOMException && err.name === 'AbortError')) {
      return;
    }
    const message = err instanceof Error ? err.message : '流式对话请求失败';
    callbacks.onError?.({ code: 'STREAM_ERROR', message });
  }
}

/** 发起新一轮对话流式请求（POST /api/v1/chat/stream），随请求上报实时 mapContext */
export async function streamChat(
  payload: ChatStreamRequest,
  callbacks: SseCallbacks,
  signal: AbortSignal
): Promise<void> {
  const url = `${API_BASE_URL}/v1/chat/stream`;
  await openPostSse(url, payload, callbacks, signal);
}

/** 通知后端中止当前会话正在运行的推演与后台任务（POST /api/v1/chat/{sessionId}/cancel） */
export async function cancelChat(sessionId: string): Promise<void> {
  await request.post(`/v1/chat/${encodeURIComponent(sessionId)}/cancel`);
}
