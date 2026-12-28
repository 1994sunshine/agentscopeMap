// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Spring 托管异步执行器与定时调度器配置（遵循阿里巴巴 Java 开发手册并发规约）。
 * <ul>
 *     <li>{@code sseHeartbeatScheduler}：Spring 托管的 SSE 心跳调度器，停机时自动优雅回收；</li>
 *     <li>{@code agentVirtualExecutor}：Spring Boot 3.5 原生虚拟线程执行器，统一承载 ReAct 流式推理与断连回调并托管停机排空。</li>
 * </ul>
 */
@Configuration
public class AsyncExecutorConfig {

    private static final int HEARTBEAT_POOL_SIZE = 1;
    private static final int AWAIT_TERMINATION_SECONDS = 5;
    private static final long TASK_TERMINATION_TIMEOUT_MS = 5000L;

    /** 创建 Spring 托管的 SSE 定时心跳调度器（守护线程，停机时自动关闭） */
    @Bean(name = "sseHeartbeatScheduler")
    public TaskScheduler sseHeartbeatScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(HEARTBEAT_POOL_SIZE);
        scheduler.setThreadNamePrefix("sse-heartbeat-");
        scheduler.setDaemon(true);
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        scheduler.initialize();
        return scheduler;
    }

    /** 创建基于 Java 21 虚拟线程的异步执行器，用于承载 ReAct 流式推理与断连回调 */
    @Bean(name = "agentVirtualExecutor")
    public AsyncTaskExecutor agentVirtualExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("map-agent-vt-");
        executor.setVirtualThreads(true);
        executor.setTaskTerminationTimeout(TASK_TERMINATION_TIMEOUT_MS);
        return executor;
    }
}
