// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import request from './request';
import type { SkillSummary } from '@/types/agent';

/** 查询后端可用的内置地图技能列表 */
export async function listSkills(): Promise<SkillSummary[]> {
  const res = (await request.get('/v1/skills')) as SkillSummary[];
  return Array.isArray(res) ? res : [];
}
