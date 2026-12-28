// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.service;

import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 按用户维度的固定时间窗口限流服务（兼容 Redis 5.0 基础命令 {@code INCR} + {@code EXPIRE}）。
 * 当 Redis 禁用或网络不可达时，自动无缝降级到本地内存固定窗口计数器，防止单用户刷爆大模型或高德 API 额度。
 */
@Slf4j
@Service
public class RateLimitService {

    private static final String KEY_PREFIX = "ratelimit:chat:";
    private static final long WINDOW_SECONDS = 60L;
    private static final int MAX_LOCAL_WINDOW_ENTRIES = 5000;

    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;

    @Value("${app.rate-limit.enabled:true}")
    private boolean enabled;

    @Value("${app.rate-limit.chat-per-minute:20}")
    private int chatPerMinute;

    /** Redis 不可用时的本地内存限流窗口表 */
    private final ConcurrentHashMap<String, WindowCounter> memoryWindows = new ConcurrentHashMap<>();

    public RateLimitService(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Value("${app.redis.enabled:true}") boolean redisEnabled
    ) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.redisEnabled = redisEnabled && this.redisTemplate != null;
    }

    /**
     * 校验指定用户在当前 1 分钟窗口内是否超出对话请求配额，超限时抛出 HTTP 429 {@link ErrorCode#RATE_LIMITED}。
     */
    public void checkChatRateLimit(Long userId) {
        if (!enabled || userId == null || chatPerMinute <= 0) {
            return;
        }
        checkLimit(userId, chatPerMinute);
    }

    /**
     * 按自定义阈值执行单用户分钟级限流检查（便于测试和扩展不同接口限额）。
     */
    public void checkLimit(Long userId, int limitPerMinute) {
        if (!enabled || userId == null || limitPerMinute <= 0) {
            return;
        }
        long currentMinuteBucket = Instant.now().getEpochSecond() / WINDOW_SECONDS;
        String key = KEY_PREFIX + userId + ":" + currentMinuteBucket;
        long currentCount = incrementAndGet(key);
        if (currentCount > limitPerMinute) {
            log.warn("Rate limit exceeded for userId={}: {}/min (limit={})", userId, currentCount, limitPerMinute);
            throw new BusinessException(
                    ErrorCode.RATE_LIMITED,
                    "请求过于频繁（每分钟上限 " + limitPerMinute + " 次），请稍后再试"
            );
        }
    }

    /** 清理本地内存限流计数（供单元测试隔离使用） */
    public void resetLocalCounters() {
        memoryWindows.clear();
    }

    /** 递增指定时间桶的请求计数：优先通过 Redis {@code INCR + EXPIRE} 原子计数，故障时降级本地内存计数 */
    private long incrementAndGet(String key) {
        if (redisEnabled) {
            try {
                Long count = redisTemplate.opsForValue().increment(key);
                if (count != null) {
                    if (count == 1L) {
                        redisTemplate.expire(key, Duration.ofSeconds(WINDOW_SECONDS + 5));
                    }
                    return count;
                }
            } catch (Exception ex) {
                log.debug("Redis rate limit INCR failed for {}, falling back to local counter: {}", key, ex.getMessage());
            }
        }
        return incrementLocal(key);
    }

    /** 本地固定窗口原子计数实现：超限时先清理过期桶，若仍超限按最早过期时间淘汰 20% 保证内存有界 */
    private long incrementLocal(String key) {
        Instant now = Instant.now();
        if (memoryWindows.size() >= MAX_LOCAL_WINDOW_ENTRIES) {
            memoryWindows.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
            if (memoryWindows.size() >= MAX_LOCAL_WINDOW_ENTRIES) {
                int evictCount = Math.max(1, MAX_LOCAL_WINDOW_ENTRIES / 5);
                List<String> victims = memoryWindows.entrySet().stream()
                        .sorted(Comparator.comparing(e -> e.getValue().expiresAt()))
                        .limit(evictCount)
                        .map(Map.Entry::getKey)
                        .toList();
                victims.forEach(memoryWindows::remove);
            }
        }
        WindowCounter counter = memoryWindows.compute(key, (k, existing) -> {
            if (existing == null || now.isAfter(existing.expiresAt())) {
                return new WindowCounter(new AtomicInteger(1), now.plusSeconds(WINDOW_SECONDS + 5));
            }
            existing.count().incrementAndGet();
            return existing;
        });
        return counter.count().get();
    }

    private record WindowCounter(AtomicInteger count, Instant expiresAt) {
    }
}
