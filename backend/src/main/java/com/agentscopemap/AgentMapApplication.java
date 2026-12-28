// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap;

import cn.dev33.satoken.dao.SaTokenDaoForRedisTemplate;
import io.agentscope.spring.boot.AgentscopeAutoConfiguration;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * AgentScopeMap 后端应用启动入口（Spring Boot 3.5 + Java 21 虚拟线程 + AgentScope 2.1.0-beta2）。
 * 显式排除 {@link AgentscopeAutoConfiguration} 与 {@link SaTokenDaoForRedisTemplate}，
 * 分别由自定义配置类按 {@code llm.*} 与 {@code app.redis.enabled} 统一装配。
 */
@SpringBootApplication(exclude = {AgentscopeAutoConfiguration.class, SaTokenDaoForRedisTemplate.class})
@MapperScan("com.agentscopemap.mapper")
public class AgentMapApplication {

    /** 启动 Spring Boot 应用主入口 */
    public static void main(String[] args) {
        SpringApplication.run(AgentMapApplication.class, args);
    }
}
