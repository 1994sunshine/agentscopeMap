// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.security.AuthContext;
import com.agentscopemap.service.ArtifactCacheService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 大体积地图产物拉取控制器：配合 SSE {@code LOAD_ARTIFACT} 指令，按需返回缓存的完整 GeoJSON 负载。
 */
@Tag(name = "Artifacts", description = "大体积 GeoJSON 产物按需拉取接口")
@RestController
@RequestMapping("/api/v1/artifacts")
@RequiredArgsConstructor
public class ArtifactController {

    private final ArtifactCacheService artifactCacheService;

    /** 按当前登录用户权限校验并拉取指定 ID 的外置大体积 GeoJSON 产物，不存在或过期抛 404 */
    @Operation(summary = "拉取缓存在 Redis/内存中的大 GeoJSON 或地图样式产物（校验归属权限）")
    @GetMapping(value = "/{artifactId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> getArtifact(@PathVariable String artifactId) {
        Long userId = AuthContext.currentUserId();
        String json = artifactCacheService.getArtifactJson(userId, artifactId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ARTIFACT_NOT_FOUND, "地图产物不存在或已过期: " + artifactId));
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(json);
    }
}
