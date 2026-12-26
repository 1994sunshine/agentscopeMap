// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { MapActionEventData, TokenUsage } from './sse';

/** 会话运行状态：空闲 / 推演中 */
export type SessionStatus = 'IDLE' | 'RUNNING' | string;

/** 历史会话摘要信息 */
export interface ChatSession {
  sessionId: string;
  title: string;
  status?: SessionStatus;
  createdAt?: string;
  updatedAt?: string;
}

/** 单次工具调用记录（用于 ToolCallCard 实时状态与耗时展示） */
export interface ToolCallRecord {
  toolCallId: string;
  toolName: string;
  displayName: string;
  args?: Record<string, unknown>;
  status: 'running' | 'success' | 'error';
  summary?: string;
  startedAt?: number;
  durationMs?: number;
  data?: Record<string, unknown>;
}

/** 前端展示的对话消息模型（含思考过程、工具调用与关联地图指令） */
export interface ChatMessage {
  id: string;
  sessionId: string;
  role: 'user' | 'assistant' | 'system';
  content: string;
  thinking?: string;
  toolCalls: ToolCallRecord[];
  mapActions: MapActionEventData[];
  tokenUsage?: TokenUsage;
  error?: string;
  isStreaming?: boolean;
  createdAt: string;
}
