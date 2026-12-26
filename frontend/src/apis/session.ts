// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import request from './request';
import type { SessionContextStatus } from '@/types/agent';
import type { ChatMessage, ChatSession, ToolCallRecord } from '@/types/chat';
import type { MapActionEventData, TokenUsage } from '@/types/sse';

interface RawSession {
  sessionId?: string;
  id?: string;
  title?: string;
  status?: string;
  createdAt?: string;
  created_at?: string;
  updatedAt?: string;
  updated_at?: string;
}

interface RawMessage {
  id?: string | number;
  messageId?: string;
  sessionId?: string;
  session_id?: string;
  role?: string;
  content?: string;
  thinking?: string;
  reasoningContent?: string;
  reasoning_content?: string;
  toolCalls?: unknown;
  tool_calls?: unknown;
  mapActions?: unknown;
  map_actions?: unknown;
  tokenUsage?: TokenUsage;
  token_usage?: TokenUsage;
  createdAt?: string;
  created_at?: string;
}

/** 安全解析后端返回的 JSONB 字段（兼容字符串或已反序列化对象） */
const safeJsonParse = <T>(val: unknown, fallback: T): T => {
  if (val == null) return fallback;
  if (typeof val === 'string') {
    try {
      return JSON.parse(val) as T;
    } catch {
      return fallback;
    }
  }
  return val as T;
};

/** 将后端会话 DTO（兼容 camelCase 与 snake_case）标准化为前端 ChatSession */
const normalizeSession = (raw: RawSession): ChatSession => ({
  sessionId: String(raw.sessionId || raw.id || ''),
  title: raw.title?.trim() || '新地图对话',
  status: raw.status || 'IDLE',
  createdAt: raw.createdAt || raw.created_at,
  updatedAt: raw.updatedAt || raw.updated_at || raw.createdAt || raw.created_at,
});

/** 将历史消息中的工具调用记录标准化为 ToolCallRecord 数组 */
const normalizeToolCalls = (raw: unknown): ToolCallRecord[] => {
  const list = safeJsonParse<Record<string, unknown>[]>(raw, []);
  if (!Array.isArray(list)) return [];
  return list.map((item, idx) => ({
    toolCallId: String(item.toolCallId || item.id || `tool-${idx}`),
    toolName: String(item.toolName || item.name || 'unknown_tool'),
    displayName: String(item.displayName || item.toolName || item.name || '工具调用'),
    args: (item.args || item.arguments) as Record<string, unknown> | undefined,
    status: item.success === false || item.status === 'error' ? 'error' : 'success',
    summary: typeof item.summary === 'string' ? item.summary : undefined,
    durationMs: typeof item.durationMs === 'number' ? item.durationMs : undefined,
    data: item.data as Record<string, unknown> | undefined,
  }));
};

/** 将历史消息关联的地图指令快照过滤并标准化为 MapActionEventData 数组 */
const normalizeMapActions = (raw: unknown): MapActionEventData[] => {
  const list = safeJsonParse<MapActionEventData[]>(raw, []);
  return Array.isArray(list) ? list.filter((a) => Boolean(a && a.action)) : [];
};

/** 将后端单条历史消息标准化为前端 ChatMessage 结构 */
const normalizeMessage = (raw: RawMessage, fallbackSessionId: string, index: number): ChatMessage => {
  const roleVal = (raw.role || 'assistant').toLowerCase();
  const role: ChatMessage['role'] =
    roleVal === 'user' ? 'user' : roleVal === 'system' ? 'system' : 'assistant';

  return {
    id: String(raw.id || raw.messageId || `hist-${fallbackSessionId}-${index}`),
    sessionId: String(raw.sessionId || raw.session_id || fallbackSessionId),
    role,
    content: raw.content || '',
    thinking: raw.thinking || raw.reasoningContent || raw.reasoning_content || undefined,
    toolCalls: normalizeToolCalls(raw.toolCalls ?? raw.tool_calls),
    mapActions: normalizeMapActions(raw.mapActions ?? raw.map_actions),
    tokenUsage: raw.tokenUsage || raw.token_usage,
    createdAt: raw.createdAt || raw.created_at || new Date().toISOString(),
  };
};

/** 创建新会话并返回标准化后的会话信息 */
export async function createSession(title?: string): Promise<ChatSession> {
  const res = (await request.post('/v1/sessions', title ? { title } : {})) as RawSession;
  return normalizeSession(res);
}

/** 分页查询历史会话列表（对齐后端 limit / offset 分页参数，并兼容多种数组/包装返回格式） */
export async function listSessions(page = 1, size = 50): Promise<ChatSession[]> {
  const safeLimit = Math.max(1, Math.min(size, 100));
  const safeOffset = (Math.max(1, page) - 1) * safeLimit;
  const res = (await request.get('/v1/sessions', {
    params: { limit: safeLimit, offset: safeOffset },
  })) as RawSession[] | { records?: RawSession[]; items?: RawSession[]; list?: RawSession[]; content?: RawSession[] };

  const items = Array.isArray(res)
    ? res
    : res?.records || res?.items || res?.list || res?.content || [];

  return items.map(normalizeSession).filter((s) => Boolean(s.sessionId));
}

/** 查询指定会话的历史消息与地图动作快照（过滤底层 tool 角色中间记录） */
export async function getSessionMessages(sessionId: string): Promise<ChatMessage[]> {
  const res = (await request.get(`/v1/sessions/${encodeURIComponent(sessionId)}/messages`)) as
    | RawMessage[]
    | { messages?: RawMessage[]; records?: RawMessage[]; items?: RawMessage[] };

  const items = Array.isArray(res)
    ? res
    : res?.messages || res?.records || res?.items || [];

  return items
    .filter((m) => (m.role || '').toLowerCase() !== 'tool')
    .map((m, i) => normalizeMessage(m, sessionId, i));
}

/** 删除指定会话及其关联历史状态 */
export async function deleteSession(sessionId: string): Promise<void> {
  await request.delete(`/v1/sessions/${encodeURIComponent(sessionId)}`);
}

/** 查询指定会话的上下文轮次进度与压缩指标 */
export async function getSessionContext(sessionId: string): Promise<SessionContextStatus> {
  return (await request.get(
    `/v1/sessions/${encodeURIComponent(sessionId)}/context`
  )) as SessionContextStatus;
}

/** 手动触发指定会话的上下文摘要压缩 */
export async function compactSession(sessionId: string): Promise<SessionContextStatus> {
  return (await request.post(
    `/v1/sessions/${encodeURIComponent(sessionId)}/compact`
  )) as SessionContextStatus;
}
