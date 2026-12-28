// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.domain.dto.MapContextDto;
import com.agentscopemap.service.ArtifactCacheService;
import com.agentscopemap.service.RateLimitService;
import com.agentscopemap.service.SessionService;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndMultiUserIsolationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private ArtifactCacheService artifactCacheService;

    @Autowired
    private RateLimitService rateLimitService;

    private record RegisteredUser(Long id, String username, String token) {
        String bearer() {
            return "Bearer " + token;
        }
    }

    private RegisteredUser registerUser(String prefix) throws Exception {
        String username = prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String body = objectMapper.writeValueAsString(Map.of(
                "username", username,
                "password", "Secret123!",
                "nickname", prefix + "昵称",
                "email", username + "@example.com"
        ));
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").isNumber())
                .andExpect(jsonPath("$.user.username").value(username.toLowerCase()))
                .andReturn();
        JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
        return new RegisteredUser(node.get("user").get("id").asLong(), node.get("user").get("username").asText(), node.get("token").asText());
    }

    @Test
    void authLifecycleAndUnauthenticatedRejectionShouldWork() throws Exception {
        // 1. 未登录访问受保护接口返回 401 UNAUTHORIZED
        mockMvc.perform(get("/api/v1/sessions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // 2. 注册用户并校验重复注册（含大小写不敏感）返回 409
        RegisteredUser user = registerUser("alice");
        String dupBody = objectMapper.writeValueAsString(Map.of(
                "username", user.username().toUpperCase(),
                "password", "Secret123!"
        ));
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dupBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_EXISTS"));

        // 3. 错误密码登录返回 401 INVALID_CREDENTIALS
        String badLogin = objectMapper.writeValueAsString(Map.of(
                "username", user.username(),
                "password", "WrongPassword!"
        ));
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badLogin))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        // 4. 正确登录（含大写用户名归一）返回新 JWT
        String goodLogin = objectMapper.writeValueAsString(Map.of(
                "username", user.username().toUpperCase(),
                "password", "Secret123!"
        ));
        MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(goodLogin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.id").value(user.id()))
                .andReturn();
        String loginToken = objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("token").asText();

        // 5. 携带 Bearer Token 访问 /auth/me 与 /auth/logout
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + loginToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.id()))
                .andExpect(jsonPath("$.username").value(user.username()));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + loginToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loggedOut").value(true));

        // 6. 验证服务端持久层已即时吊销该 JWT：登出后重放旧 Token 必须返回 401
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + loginToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void multiUserSessionAndArtifactIsolationShouldEnforce403() throws Exception {
        RegisteredUser userA = registerUser("userA");
        RegisteredUser userB = registerUser("userB");

        // User A 创建会话、消息与地图产物
        MvcResult createA = mockMvc.perform(post("/api/v1/sessions")
                        .header("Authorization", userA.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"UserA 私有会话\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String sessionA = objectMapper.readTree(createA.getResponse().getContentAsString()).get("id").asText();
        sessionService.updateSessionMapContext(sessionA, MapContextDto.builder()
                .center(new MapContextDto.CenterDto(120.164052, 30.254642))
                .zoom(12.5)
                .build());
        sessionService.saveMessage(sessionA, "user", "UserA 秘密提问", null, null, null, null);
        String artifactA = artifactCacheService.storeArtifact(userA.id(), Map.of("type", "FeatureCollection", "features", List.of()));

        // User B 创建自己的会话
        MvcResult createB = mockMvc.perform(post("/api/v1/sessions")
                        .header("Authorization", userB.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"UserB 私有会话\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String sessionB = objectMapper.readTree(createB.getResponse().getContentAsString()).get("id").asText();

        // User B 列表只能看到自己的会话，看不到 User A 的会话
        MvcResult listB = mockMvc.perform(get("/api/v1/sessions")
                        .header("Authorization", userB.bearer()))
                .andExpect(status().isOk())
                .andReturn();
        String listBJson = listB.getResponse().getContentAsString();
        assertThat(listBJson).contains(sessionB).doesNotContain(sessionA);

        // User B 越权读取 User A 消息 -> 403
        mockMvc.perform(get("/api/v1/sessions/{id}/messages", sessionA)
                        .header("Authorization", userB.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // User B 越权删除 User A 会话 -> 403
        mockMvc.perform(delete("/api/v1/sessions/{id}", sessionA)
                        .header("Authorization", userB.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // User B 越权中止 User A 对话 -> 403
        mockMvc.perform(post("/api/v1/chat/{id}/cancel", sessionA)
                        .header("Authorization", userB.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // User B 越权在 User A 会话上发起流式对话 -> 403
        String hijackChat = objectMapper.writeValueAsString(Map.of(
                "sessionId", sessionA,
                "message", "尝试注入其他用户会话"
        ));
        mockMvc.perform(post("/api/v1/chat/stream")
                        .header("Authorization", userB.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hijackChat))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // User B 越权拉取 User A 的大 GeoJSON 产物 -> 403
        mockMvc.perform(get("/api/v1/artifacts/{artifactId}", artifactA)
                        .header("Authorization", userB.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // User A 自己访问产物正常 200
        mockMvc.perform(get("/api/v1/artifacts/{artifactId}", artifactA)
                        .header("Authorization", userA.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FeatureCollection"));
    }

    @Test
    void perUserRateLimitShouldReturn429WithoutAffectingOtherUsers() throws Exception {
        rateLimitService.resetLocalCounters();
        RegisteredUser user1 = registerUser("rl1");
        RegisteredUser user2 = registerUser("rl2");

        // 直接验证限流器：每分钟上限 2 次，第 3 次抛出 429 RATE_LIMITED，且不影响 user2
        rateLimitService.checkLimit(user1.id(), 2);
        rateLimitService.checkLimit(user1.id(), 2);
        assertThatThrownBy(() -> rateLimitService.checkLimit(user1.id(), 2))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.RATE_LIMITED);

        // user2 拥有独立限流桶，不受 user1 影响
        rateLimitService.checkLimit(user2.id(), 2);

        // 通过 HTTP 接口验证超过默认 20 次/分钟后返回 429
        rateLimitService.resetLocalCounters();
        for (int i = 0; i < 20; i++) {
            rateLimitService.checkChatRateLimit(user1.id());
        }
        String chatBody = objectMapper.writeValueAsString(Map.of("message", "触发限流测试"));
        mockMvc.perform(post("/api/v1/chat/stream")
                        .header("Authorization", user1.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(chatBody))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }
}
