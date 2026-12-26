// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import request from './request';
import type { ArtifactResponse } from '@/types/sse';

/** 按 artifactId 从后端拉取大体积 GeoJSON 产物（避免超大几何直接阻塞 SSE 通道） */
export async function getArtifact(artifactId: string): Promise<ArtifactResponse> {
  const res = (await request.get(`/v1/artifacts/${encodeURIComponent(artifactId)}`)) as ArtifactResponse;
  return res;
}
