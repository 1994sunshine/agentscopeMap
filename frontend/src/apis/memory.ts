// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import request from './request';
import type { MemoryCategory, MemoryUpsertRequest, UserMemory } from '@/types/agent';

/** 查询当前登录用户的长期记忆列表 */
export async function listMemories(params?: {
  category?: MemoryCategory | '';
  keyword?: string;
}): Promise<UserMemory[]> {
  const query: Record<string, string> = {};
  if (params?.category) query.category = params.category;
  if (params?.keyword?.trim()) query.keyword = params.keyword.trim();
  const res = (await request.get('/v1/memories', { params: query })) as UserMemory[];
  return Array.isArray(res) ? res : [];
}

/** 新增或按同分类同标题覆盖一条长期记忆 */
export async function createMemory(payload: MemoryUpsertRequest): Promise<UserMemory> {
  return (await request.post('/v1/memories', payload)) as UserMemory;
}

/** 更新指定长期记忆 */
export async function updateMemory(id: number, payload: MemoryUpsertRequest): Promise<UserMemory> {
  return (await request.put(`/v1/memories/${id}`, payload)) as UserMemory;
}

/** 删除单条长期记忆 */
export async function deleteMemory(id: number): Promise<void> {
  await request.delete(`/v1/memories/${id}`);
}

/** 清空当前用户的全部长期记忆 */
export async function clearMemories(): Promise<void> {
  await request.delete('/v1/memories');
}
