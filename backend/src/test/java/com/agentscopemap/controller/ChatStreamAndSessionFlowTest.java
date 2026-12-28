// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.agent.MapAgentFactory;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.domain.event.MapActionType;
import com.agentscopemap.service.ArtifactCacheService;
import com.agentscopemap.service.SessionService;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChatStreamAndSessionFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MapAgentFactory agentFactory;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private ArtifactCacheService artifactCacheService;

    private record TestAuth(Long userId, String bearerHeader) {
    }

    private TestAuth registerTestUser() throws Exception {
        String username = "u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String body = objectMapper.writeValueAsString(Map.of(
                "username", username,
                "password", "Pass123456",
                "nickname", "测试用户"
        ));
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return new TestAuth(json.get("user").get("id").asLong(), "Bearer " + json.get("token").asText());
    }

    @Test
    void agentScopeToolkitShouldRegisterAll18Tools() {
        Toolkit toolkit = agentFactory.getSharedToolkit();
        assertThat(toolkit).isSameAs(agentFactory.getSharedToolkit());
        assertThat(toolkit.getToolNames()).containsExactlyInAnyOrder(
                "amap_geocode", "amap_regeocode", "amap_ip_location", "amap_weather",
                "amap_poi_search", "amap_around_search", "amap_poi_detail",
                "amap_driving", "amap_walking", "amap_bicycling", "amap_transit", "amap_distance",
                "map_get_state", "map_get_style_summary", "map_update_state", "map_update_layer_style",
                "record_to_memory", "retrieve_from_memory"
        );
    }

    @Test
    void sessionCrudAndPersistedMapActionsShouldWorkEndToEnd() throws Exception {
        TestAuth auth = registerTestUser();

        // 1. 创建会话
        MvcResult createRes = mockMvc.perform(post("/api/v1/sessions")
                        .header("Authorization", auth.bearerHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"西湖路径规划测试\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.title").value("西湖路径规划测试"))
                .andExpect(jsonPath("$.status").value("IDLE"))
                .andReturn();

        JsonNode created = objectMapper.readTree(createRes.getResponse().getContentAsString());
        String sessionId = created.get("id").asText();

        // 2. 写入带 mapActions 的助手消息，校验历史回放接口
        MapActionPayload flyTo = MapActionPayload.of(MapActionType.FLY_TO, Map.of("lng", 120.16, "lat", 30.25, "zoom", 14));
        sessionService.saveMessage(sessionId, "assistant", "已为您定位到西湖景区", null, List.of(), List.of(flyTo), null);

        mockMvc.perform(get("/api/v1/sessions/{sessionId}/messages", sessionId)
                        .header("Authorization", auth.bearerHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role").value("assistant"))
                .andExpect(jsonPath("$[0].mapActions[0].action").value("FLY_TO"));

        // 3. 查询会话列表
        mockMvc.perform(get("/api/v1/sessions")
                        .header("Authorization", auth.bearerHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(sessionId));

        // 4. 取消非运行中会话应安全返回 cancelled=false
        mockMvc.perform(post("/api/v1/chat/{sessionId}/cancel", sessionId)
                        .header("Authorization", auth.bearerHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.cancelled").value(false));

        // 5. 删除会话
        mockMvc.perform(delete("/api/v1/sessions/{sessionId}", sessionId)
                        .header("Authorization", auth.bearerHeader()))
                .andExpect(status().isNoContent());
    }

    @Test
    void artifactEndpointShouldReturnStoredGeoJsonForOwner() throws Exception {
        TestAuth auth = registerTestUser();
        String artifactId = artifactCacheService.storeArtifact(
                auth.userId(),
                Map.of("type", "FeatureCollection", "features", List.of())
        );

        mockMvc.perform(get("/api/v1/artifacts/{artifactId}", artifactId)
                        .header("Authorization", auth.bearerHeader()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.type").value("FeatureCollection"));
    }
}
