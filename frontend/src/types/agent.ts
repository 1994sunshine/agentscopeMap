// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

/** 长期记忆业务分类：常用地点 / 出行偏好 / 收藏与事实 */
export type MemoryCategory = 'LOCATION' | 'PREFERENCE' | 'FACT';

/** 单会话上下文轮次进度与压缩状态（对应 GET/POST /api/v1/sessions/{id}/context|compact） */
export interface SessionContextStatus {
  /** 会话唯一 ID */
  sessionId: string;
  /** 当前已完成问答轮次 */
  turnCount: number;
  /** 单会话轮次硬上限（默认 15） */
  maxTurns: number;
  /** 活跃上下文估算 Token 数 */
  estimatedTokens: number;
  /** 触发自动压缩的 Token 预算基准 */
  tokenBudget: number;
  /** 上下文占用比例（0.0 ~ 1.0） */
  usageRatio: number;
  /** 累计已执行上下文压缩次数 */
  compactedCount: number;
  /** 最近一次压缩时间（ISO 字符串） */
  lastCompactedAt?: string | null;
  /** 最新结构化历史压缩摘要 */
  contextSummary?: string | null;
  /** 是否已达到单会话轮次硬上限 */
  turnLimitReached: boolean;
}

/** 用户跨会话长期记忆条目（按登录用户隔离） */
export interface UserMemory {
  /** 记忆主键 ID */
  id: number;
  /** 记忆分类 */
  category: MemoryCategory;
  /** 简短标题（同分类下唯一，用于去重覆盖） */
  title: string;
  /** 记忆正文内容 */
  content: string;
  /** 逗号分隔检索标签 */
  tags?: string | null;
  /** 可选结构化扩展信息（如坐标、城市） */
  metadata?: Record<string, unknown> | null;
  /** 重要度权重（1~5） */
  importance: number;
  /** 累计被召回命中次数 */
  accessCount?: number;
  /** 最近一次被召回时间 */
  lastAccessedAt?: string | null;
  createdAt?: string;
  updatedAt?: string;
}

/** 创建或编辑长期记忆请求载荷 */
export interface MemoryUpsertRequest {
  category: MemoryCategory;
  title: string;
  content: string;
  tags?: string;
  importance?: number;
}

/** AgentScope 内置技能目录摘要（对应 GET /api/v1/skills） */
export interface SkillSummary {
  /** 技能唯一标识（如 trip-planner / commute-comparator / around-scout） */
  name: string;
  /** 前端展示中文名 */
  displayName: string;
  /** 技能适用场景与工作流简介 */
  description: string;
  /** 推荐示例提问 */
  examplePrompt?: string;
}
