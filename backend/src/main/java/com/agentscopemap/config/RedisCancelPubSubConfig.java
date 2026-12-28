// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import com.agentscopemap.agent.MapAgentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 基于 Redis Pub/Sub 的多实例集群任务取消订阅配置。
 * 当 {@code app.redis.enabled=true} 且存在可用 Redis 连接工厂时，各后端节点共同订阅
 * {@value MapAgentService#REDIS_CANCEL_CHANNEL} 频道，使 {@code POST /api/v1/chat/{sessionId}/cancel}
 * 即使命中非持有 SSE 的节点也能跨实例实时中止对应 ReAct 推理任务；Redis 禁用时自动不装配。
 */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true", matchIfMissing = true)
public class RedisCancelPubSubConfig {

    /** 注册 Redis 取消信号监听容器（若当前环境未提供 RedisConnectionFactory 则安全跳过） */
    @Bean
    public RedisMessageListenerContainer cancelSignalListenerContainer(
            ObjectProvider<RedisConnectionFactory> connectionFactoryProvider,
            MapAgentService mapAgentService
    ) {
        RedisConnectionFactory factory = connectionFactoryProvider.getIfAvailable();
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        if (factory == null) {
            log.debug("No RedisConnectionFactory available, skipping cluster cancel Pub/Sub subscription");
            return container;
        }
        container.setConnectionFactory(factory);
        container.addMessageListener(
                (Message message, byte[] pattern) -> {
                    String sessionId = new String(message.getBody(), StandardCharsets.UTF_8).trim();
                    if (!sessionId.isEmpty()) {
                        mapAgentService.handleRemoteCancelSignal(sessionId);
                    }
                },
                new ChannelTopic(MapAgentService.REDIS_CANCEL_CHANNEL)
        );
        log.info("Subscribed to Redis Pub/Sub cancel channel: {}", MapAgentService.REDIS_CANCEL_CHANNEL);
        return container;
    }
}
