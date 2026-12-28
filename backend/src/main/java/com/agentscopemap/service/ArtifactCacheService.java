// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * 超大 GeoJSON / 地图样式产物暂存服务（默认 TTL 30 分钟，带用户归属隔离）。
 * 存储时绑定 {@code ownerUserId}，拉取时严格校验调用方身份，防止跨用户读取临时地图数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactCacheService {

    private static final String KEY_PREFIX = "map:artifact:";
    private static final Duration ARTIFACT_TTL = Duration.ofMinutes(30);

    private final CacheStoreService cacheStore;
    private final ObjectMapper objectMapper;

    /** 序列化并缓存大对象（绑定归属用户 ID），返回唯一 {@code artifactId} */
    public String storeArtifact(Long ownerUserId, Object payload) {
        String artifactId = UUID.randomUUID().toString().replace("-", "");
        try {
            String payloadJson = objectMapper.writeValueAsString(payload);
            StoredArtifactEnvelope envelope = new StoredArtifactEnvelope(ownerUserId, payloadJson);
            String wrappedJson = objectMapper.writeValueAsString(envelope);
            cacheStore.set(KEY_PREFIX + artifactId, wrappedJson, ARTIFACT_TTL);
            return artifactId;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize map artifact", ex);
        }
    }

    /**
     * 按需拉取缓存的地图产物 JSON，并校验请求用户是否为产物归属者。
     * 若产物归属其他用户则抛出 HTTP 403 {@link ErrorCode#ACCESS_DENIED}。
     */
    public Optional<String> getArtifactJson(Long requesterUserId, String artifactId) {
        if (artifactId == null || artifactId.isBlank()) {
            return Optional.empty();
        }
        Optional<String> raw = cacheStore.get(KEY_PREFIX + artifactId);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            StoredArtifactEnvelope envelope = objectMapper.readValue(raw.get(), StoredArtifactEnvelope.class);
            if (envelope.ownerUserId() != null && !envelope.ownerUserId().equals(requesterUserId)) {
                throw new BusinessException(ErrorCode.ACCESS_DENIED, "无权访问其他用户的地图产物");
            }
            return Optional.ofNullable(envelope.payloadJson());
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Failed to deserialize artifact envelope {}: {}", artifactId, ex.getMessage());
            return Optional.empty();
        }
    }

    /** 带归属用户标识的缓存信封 */
    private record StoredArtifactEnvelope(Long ownerUserId, String payloadJson) {
    }
}
