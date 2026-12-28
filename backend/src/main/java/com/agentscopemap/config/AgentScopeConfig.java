// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.core.model.transport.JdkHttpTransport;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.extensions.jdbc.dialect.vendor.PostgresDialect;
import io.agentscope.extensions.jdbc.state.JdbcAgentStateStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * AgentScope 核心基础设施配置类。
 * <ul>
 *     <li>根据 {@code llm.state-store} 初始化基于 PostgreSQL 的 {@link JdbcAgentStateStore} 或内存版 {@link InMemoryAgentStateStore}，
 *         并在启动时幂等兜底建表；</li>
 *     <li>装配基于 JDK 21 原生 {@code java.net.http.HttpClient} 的共享 {@link JdkHttpTransport}，
 *         避免与 Spring Boot 3.5 管理的 Netty 4.1 / Reactor Netty 1.2 版本冲突。</li>
 * </ul>
 */
@Slf4j
@Configuration
public class AgentScopeConfig {

    /** 共享大模型 HTTP 传输客户端（基于 JDK 21 HttpClient，天然适配虚拟线程且零 Netty 版本冲突） */
    @Bean(destroyMethod = "close")
    public HttpTransport agentScopeHttpTransport() {
        log.info("Initializing AgentScope JdkHttpTransport (JDK 21 native HttpClient)");
        return JdkHttpTransport.builder().build();
    }

    /** 创建 AgentScope 状态存储 Bean：优先按配置初始化 PostgreSQL JDBC 持久层，失败时安全降级为内存实现 */
    @Bean
    public AgentStateStore agentStateStore(LlmProperties llmProperties, ObjectProvider<DataSource> dataSourceProvider) {
        if ("jdbc".equalsIgnoreCase(llmProperties.getStateStore())) {
            DataSource ds = dataSourceProvider.getIfAvailable();
            if (ds != null) {
                try {
                    PostgresDialect dialect = new PostgresDialect();
                    ensureSessionStateTables(ds, dialect);
                    log.info("Initializing AgentScope JdbcAgentStateStore with PostgresDialect");
                    return new JdbcAgentStateStore(ds, dialect);
                } catch (Exception ex) {
                    log.warn("Failed to initialize JdbcAgentStateStore, falling back to InMemoryAgentStateStore: {}", ex.getMessage());
                }
            }
        }
        log.info("Initializing AgentScope InMemoryAgentStateStore");
        return new InMemoryAgentStateStore();
    }

    /** 幂等执行方言建表 DDL（IF NOT EXISTS），防止未启用 Flyway 时首次对话缺少 agentscope_sessions 表 */
    private void ensureSessionStateTables(DataSource dataSource, PostgresDialect dialect) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            for (String ddl : dialect.sessionStateCreateTableDdls()) {
                stmt.execute(ddl);
            }
        }
    }
}
