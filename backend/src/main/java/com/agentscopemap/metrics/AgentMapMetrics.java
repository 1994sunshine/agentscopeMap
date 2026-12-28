// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

/**
 * AgentScopeMap 统一业务指标埋点服务（基于 Micrometer，经 {@code /actuator/prometheus} 暴露给 Prometheus/Grafana）。
 * <p>
 * 覆盖核心 AI 与 GIS 可观测性指标：
 * <ul>
 *     <li>{@code agentscopemap_sse_active_connections}：当前活跃 SSE 流式连接数；</li>
 *     <li>{@code agentscopemap_chat_turns_total} / {@code agentscopemap_chat_turn_duration_seconds}：对话轮次结果与端到端耗时；</li>
 *     <li>{@code agentscopemap_llm_tokens_total}：大模型 Prompt / Completion Token 消耗累计；</li>
 *     <li>{@code agentscopemap_tool_calls_total}：各 Agent 工具调用次数与成功率；</li>
 *     <li>{@code agentscopemap_amap_requests_total} / {@code agentscopemap_amap_request_duration_seconds}：高德缓存命中率与外部接口耗时；</li>
 *     <li>{@code agentscopemap_context_compactions_total} / {@code agentscopemap_memory_ops_total}：上下文压缩与长期记忆命中统计。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AgentMapMetrics {

    private static final String METRIC_SSE_ACTIVE = "agentscopemap.sse.active.connections";
    private static final String METRIC_CHAT_TURNS = "agentscopemap.chat.turns";
    private static final String METRIC_CHAT_DURATION = "agentscopemap.chat.turn.duration";
    private static final String METRIC_LLM_TOKENS = "agentscopemap.llm.tokens";
    private static final String METRIC_TOOL_CALLS = "agentscopemap.tool.calls";
    private static final String METRIC_AMAP_REQUESTS = "agentscopemap.amap.requests";
    private static final String METRIC_AMAP_DURATION = "agentscopemap.amap.request.duration";
    private static final String METRIC_COMPACTIONS = "agentscopemap.context.compactions";
    private static final String METRIC_MEMORY_OPS = "agentscopemap.memory.ops";

    private final MeterRegistry meterRegistry;

    /** 绑定当前活跃 SSE 会话数量 Gauge（直接读取 MapAgentService 活跃句柄表，避免计数漂移） */
    public void registerActiveSseGauge(Supplier<Number> activeCountSupplier) {
        Gauge.builder(METRIC_SSE_ACTIVE, activeCountSupplier)
                .description("Current number of active SSE agent streaming connections")
                .register(meterRegistry);
    }

    /** 记录单轮对话结束结果（outcome 取值：success / cancelled / error / turn_limit / not_configured） */
    public void recordChatTurn(String outcome) {
        Counter.builder(METRIC_CHAT_TURNS)
                .description("Total chat turns grouped by outcome")
                .tag("outcome", safeTag(outcome))
                .register(meterRegistry)
                .increment();
    }

    /** 记录单轮对话从启动到结束的端到端耗时（毫秒） */
    public void recordChatTurnDuration(long durationNanos, String outcome) {
        if (durationNanos < 0L) {
            return;
        }
        Timer.builder(METRIC_CHAT_DURATION)
                .description("End-to-end latency of an agent chat turn")
                .tag("outcome", safeTag(outcome))
                .publishPercentileHistogram(true)
                .register(meterRegistry)
                .record(Duration.ofNanos(durationNanos));
    }

    /** 记录单轮大模型 Token 消耗量（按 prompt / completion 分别累计） */
    public void recordTokenUsage(Map<String, Object> usage) {
        if (usage == null || usage.isEmpty()) {
            return;
        }
        long promptTokens = parseLong(usage.get("promptTokens"));
        long completionTokens = parseLong(usage.get("completionTokens"));
        if (promptTokens > 0L) {
            Counter.builder(METRIC_LLM_TOKENS)
                    .description("Total LLM tokens consumed by type")
                    .tag("type", "prompt")
                    .register(meterRegistry)
                    .increment(promptTokens);
        }
        if (completionTokens > 0L) {
            Counter.builder(METRIC_LLM_TOKENS)
                    .description("Total LLM tokens consumed by type")
                    .tag("type", "completion")
                    .register(meterRegistry)
                    .increment(completionTokens);
        }
    }

    /** 记录单个 Agent 工具的执行次数与成功状态 */
    public void recordToolCall(String toolName, boolean success) {
        Counter.builder(METRIC_TOOL_CALLS)
                .description("Total AgentScope tool invocations grouped by tool and success")
                .tag("tool", safeTag(toolName))
                .tag("success", String.valueOf(success))
                .register(meterRegistry)
                .increment();
    }

    /** 记录高德接口请求结果（outcome：cache_hit / api_success / api_error / timeout） */
    public void recordAmapRequest(String endpoint, String outcome) {
        Counter.builder(METRIC_AMAP_REQUESTS)
                .description("Total Amap API requests grouped by endpoint and outcome")
                .tag("endpoint", safeTag(endpoint))
                .tag("outcome", safeTag(outcome))
                .register(meterRegistry)
                .increment();
    }

    /** 记录高德外部 HTTP 真实请求耗时 */
    public void recordAmapHttpDuration(String endpoint, long durationNanos) {
        if (durationNanos < 0L) {
            return;
        }
        Timer.builder(METRIC_AMAP_DURATION)
                .description("External HTTP latency for Amap REST API calls")
                .tag("endpoint", safeTag(endpoint))
                .publishPercentileHistogram(true)
                .register(meterRegistry)
                .record(Duration.ofNanos(durationNanos));
    }

    /** 记录上下文压缩次数（trigger：auto / manual） */
    public void recordContextCompaction(String trigger) {
        Counter.builder(METRIC_COMPACTIONS)
                .description("Total session context compaction executions")
                .tag("trigger", safeTag(trigger))
                .register(meterRegistry)
                .increment();
    }

    /** 记录长期记忆操作计数（action：retrieve_hit / retrieve_miss / upsert / delete / clear） */
    public void recordMemoryOp(String action) {
        Counter.builder(METRIC_MEMORY_OPS)
                .description("Total long-term memory operations grouped by action")
                .tag("action", safeTag(action))
                .register(meterRegistry)
                .increment();
    }

    /** 规范化 Prometheus 标签值，避免空值导致 Micrometer 报错 */
    private String safeTag(String value) {
        return (value == null || value.isBlank()) ? "unknown" : value.trim();
    }

    /** 安全将数字对象解析为长整型 */
    private long parseLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        if (val instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ex) {
                return 0L;
            }
        }
        return 0L;
    }
}
