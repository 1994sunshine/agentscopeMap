// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一键值缓存服务（兼容 Windows 本地 Redis 5.0 基础命令 GET/SET/DEL/EXPIRE）。
 * 当 {@code app.redis.enabled=false} 或运行时 Redis 不可达时，自动无感降级到本地有界 TTL 内存缓存，
 * 保障高德查询与大 GeoJSON 产物缓存在无 Redis 环境下依然可用。
 */
@Slf4j
@Service
public class CacheStoreService {

    /** Redis 不可用时的本地内存缓存最大条数上限 */
    private static final int MAX_LOCAL_CACHE_ENTRIES = 2000;

    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    /** Redis 禁用或故障时的本地降级缓存（上限 2000 条，写满时自动清理过期项） */
    private final ConcurrentHashMap<String, MemoryEntry> memoryFallback = new ConcurrentHashMap<>();

    public CacheStoreService(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Value("${app.redis.enabled:true}") boolean redisEnabled
    ) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.redisEnabled = redisEnabled && this.redisTemplate != null;
    }

    /** 按键读取缓存值：优先查询 Redis，未启用或读取异常时自动回退本地内存缓存 */
    public Optional<String> get(String key) {
        if (redisEnabled) {
            try {
                String value = redisTemplate.opsForValue().get(key);
                if (value != null) {
                    return Optional.of(value);
                }
            } catch (Exception ex) {
                log.debug("Redis GET failed for key {}, falling back to memory cache: {}", key, ex.getMessage());
            }
        }
        return getFromMemory(key);
    }

    /** 写入带 TTL 过期的缓存条目：优先写入 Redis，不可用时无感降级到本地内存表 */
    public void set(String key, String value, Duration ttl) {
        if (redisEnabled) {
            try {
                redisTemplate.opsForValue().set(key, value, ttl);
                return;
            } catch (Exception ex) {
                log.debug("Redis SET failed for key {}, falling back to memory cache: {}", key, ex.getMessage());
            }
        }
        putInMemory(key, value, ttl);
    }

    /** 同时删除 Redis 与本地降级内存中的指定缓存键 */
    public void delete(String key) {
        if (redisEnabled) {
            try {
                redisTemplate.delete(key);
            } catch (Exception ex) {
                log.debug("Redis DEL failed for key {}: {}", key, ex.getMessage());
            }
        }
        memoryFallback.remove(key);
    }

    /** 从本地内存缓存读取条目，若已超过过期时间则惰性清理并返回空 */
    private Optional<String> getFromMemory(String key) {
        MemoryEntry entry = memoryFallback.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (Instant.now().isAfter(entry.expiresAt())) {
            memoryFallback.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.value());
    }

    /** 写入本地内存缓存：超过上限（2000 条）时先清理已过期项，若仍超限则按最早过期时间淘汰 20% */
    private void putInMemory(String key, String value, Duration ttl) {
        if (memoryFallback.size() >= MAX_LOCAL_CACHE_ENTRIES) {
            Instant now = Instant.now();
            memoryFallback.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
            if (memoryFallback.size() >= MAX_LOCAL_CACHE_ENTRIES) {
                int evictCount = Math.max(1, MAX_LOCAL_CACHE_ENTRIES / 5);
                List<String> victims = memoryFallback.entrySet().stream()
                        .sorted(Comparator.comparing(e -> e.getValue().expiresAt()))
                        .limit(evictCount)
                        .map(Map.Entry::getKey)
                        .toList();
                victims.forEach(memoryFallback::remove);
            }
        }
        memoryFallback.put(key, new MemoryEntry(value, Instant.now().plus(ttl)));
    }

    private record MemoryEntry(String value, Instant expiresAt) {
    }
}
