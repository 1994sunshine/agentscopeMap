// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.dao.SaTokenDaoDefaultImpl;
import cn.dev33.satoken.dao.SaTokenDaoForRedisTemplate;
import cn.dev33.satoken.jwt.StpLogicJwtForSimple;
import cn.dev33.satoken.stp.StpLogic;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Sa-Token JWT + Redis 持久层认证与密码加密配置。
 * <ul>
 *     <li>使用 {@link StpLogicJwtForSimple}：对外仍签发标准 JWT 令牌，登录态持久化在后端存储中，
 *         支持退出登录即时吊销、强制踢人下线与多实例会话共享；</li>
 *     <li>持久层默认绑定 {@link SaTokenDaoForRedisTemplate}（基于 {@code StringRedisTemplate}，兼容 Redis 5.0+）；
 *         当 {@code app.redis.enabled=false}（如单元测试环境）时自动切换为内存实现 {@link SaTokenDaoDefaultImpl}。</li>
 * </ul>
 */
@Slf4j
@Configuration
public class SaTokenConfig {

    /** 切换 Sa-Token 为 JWT Simple 模式（JWT 令牌 + 服务端持久层校验） */
    @Bean
    public StpLogic getStpLogicJwt() {
        return new StpLogicJwtForSimple();
    }

    /** 按 app.redis.enabled 开关装配 Sa-Token 持久层（生产默认 Redis，测试自动用内存实现） */
    @Bean
    public SaTokenDao saTokenDao(
            @Value("${app.redis.enabled:true}") boolean redisEnabled,
            ObjectProvider<RedisConnectionFactory> connectionFactoryProvider
    ) {
        if (redisEnabled) {
            RedisConnectionFactory factory = connectionFactoryProvider.getIfAvailable();
            if (factory != null) {
                SaTokenDaoForRedisTemplate redisDao = new SaTokenDaoForRedisTemplate();
                redisDao.init(factory);
                log.info("Initializing Sa-Token Redis persistence (SaTokenDaoForRedisTemplate + StpLogicJwtForSimple)");
                return redisDao;
            }
            log.warn("app.redis.enabled=true but no RedisConnectionFactory available, falling back to SaTokenDaoDefaultImpl");
        }
        log.info("Initializing Sa-Token in-memory persistence (SaTokenDaoDefaultImpl + StpLogicJwtForSimple)");
        return new SaTokenDaoDefaultImpl();
    }

    /** BCrypt 密码哈希器（仅引入 spring-security-crypto，不引入 Spring Security 过滤器链） */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
