// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.metrics;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Micrometer + Prometheus 监控端点与自定义 AI/GIS 业务指标集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
class MetricsAndPrometheusTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AgentMapMetrics agentMapMetrics;

    @Test
    void prometheusEndpointShouldExposeSystemAndCustomBusinessMetrics() throws Exception {
        // 触发各类业务指标采样
        agentMapMetrics.recordChatTurn("success");
        agentMapMetrics.recordChatTurnDuration(120_000_000L, "success");
        agentMapMetrics.recordTokenUsage(Map.of("promptTokens", 320, "completionTokens", 128));
        agentMapMetrics.recordToolCall("amap_driving", true);
        agentMapMetrics.recordAmapRequest("driving", "cache_hit");
        agentMapMetrics.recordContextCompaction("manual");
        agentMapMetrics.recordMemoryOp("retrieve_hit");

        MvcResult res = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn();

        String body = res.getResponse().getContentAsString();
        assertThat(body)
                .contains("agentscopemap_sse_active_connections")
                .contains("agentscopemap_chat_turns_total")
                .contains("agentscopemap_chat_turn_duration_seconds")
                .contains("agentscopemap_llm_tokens_total")
                .contains("agentscopemap_tool_calls_total")
                .contains("agentscopemap_amap_requests_total")
                .contains("agentscopemap_context_compactions_total")
                .contains("agentscopemap_memory_ops_total")
                .contains("application=\"agentscope-map-backend\"");
    }
}
