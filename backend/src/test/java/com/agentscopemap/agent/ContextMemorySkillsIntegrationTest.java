// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.agent.context.MapContextCompactionPreparer;
import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.agent.middleware.MapDynamicPromptMiddleware;
import com.agentscopemap.domain.dto.MapContextDto;
import com.agentscopemap.service.SessionService;
import com.agentscopemap.service.SkillCatalogService;
import com.agentscopemap.service.UserMemoryService;
import com.agentscopemap.tool.memory.MapMemoryTools;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.model.GenerateOptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 上下文管理（15 轮上限 + 自动/手动压缩 + 覆盖物快照）、多用户长期记忆与 AgentScope 技能系统集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ContextMemorySkillsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private MapContextCompactionPreparer compactionPreparer;

    @Autowired
    private MapAgentPromptProvider promptProvider;

    @Autowired
    private MapDynamicPromptMiddleware dynamicPromptMiddleware;

    @Autowired
    private UserMemoryService userMemoryService;

    @Autowired
    private SkillCatalogService skillCatalogService;

    @Autowired
    private MapAgentFactory mapAgentFactory;

    @Autowired
    private MapMemoryTools mapMemoryTools;

    private record AuthUser(Long userId, String token) {
    }

    private AuthUser registerAndGetUser(String prefix) throws Exception {
        String username = (prefix + "_" + UUID.randomUUID().toString().substring(0, 8)).toLowerCase();
        String body = """
                {"username":"%s","password":"Password123!","nickname":"%s"}
                """.formatted(username, prefix);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new AuthUser(json.get("user").get("id").asLong(), json.get("token").asText());
    }

    @Test
    void shouldSupportManualCompactionAndEnforce15TurnHardLimit() throws Exception {
        AuthUser user = registerAndGetUser("ctxuser");

        MvcResult createRes = mockMvc.perform(post("/api/v1/sessions")
                        .header("Authorization", "Bearer " + user.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"上下文压缩测试\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String sessionId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asText();

        for (int i = 1; i <= 6; i++) {
            sessionService.saveMessage(sessionId, "user", "第" + i + "轮：帮我查杭州西湖附近咖啡馆", null, null, null, null);
            sessionService.saveMessage(sessionId, "assistant", "已为您找到第" + i + "批咖啡馆并标注坐标", null, null, null, null);
            sessionService.incrementTurnCount(sessionId);
        }

        // 查询上下文指标
        mockMvc.perform(get("/api/v1/sessions/" + sessionId + "/context")
                        .header("Authorization", "Bearer " + user.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnCount").value(6))
                .andExpect(jsonPath("$.maxTurns").value(15))
                .andExpect(jsonPath("$.turnLimitReached").value(false));

        // 手动触发压缩：验证将全部 6 轮（含最近 4 轮）纳入摘要，防止 StateStore 清空后失忆
        MvcResult compactRes = mockMvc.perform(post("/api/v1/sessions/" + sessionId + "/compact")
                        .header("Authorization", "Bearer " + user.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.compactedCount").value(1))
                .andReturn();
        JsonNode compactJson = objectMapper.readTree(compactRes.getResponse().getContentAsString());
        assertThat(compactJson.get("contextSummary").asText())
                .isNotBlank()
                .contains("第6轮");

        // 验证重启自愈逻辑能将僵尸 RUNNING 会话复位为 IDLE
        sessionService.updateSessionStatus(sessionId, "RUNNING");
        assertThat(sessionService.resetOrphanedRunningSessions()).isGreaterThanOrEqualTo(1);
        assertThat(sessionService.findSessionById(sessionId).getStatus()).isEqualTo("IDLE");

        // 模拟推进到 15 轮上限，验证第 16 轮被硬拦截
        for (int i = 7; i <= 15; i++) {
            sessionService.incrementTurnCount(sessionId);
        }
        mockMvc.perform(post("/api/v1/chat/stream")
                        .header("Authorization", "Bearer " + user.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sessionId":"%s","message":"第16轮继续问"}
                                """.formatted(sessionId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SESSION_TURN_LIMIT_EXCEEDED"));
    }

    @Test
    void shouldAutoCompactWhenExceedingTurnThresholdAndFoldLongToolOutputs() {
        List<Msg> messages = new ArrayList<>();
        messages.add(Msg.builder().role(MsgRole.SYSTEM).name("system").textContent("系统提示词").build());
        String longToolOutput = "高德POI详细信息".repeat(150);

        // 构造 9 轮历史（超过默认 8 轮自动压缩阈值），验证裁剪并生成摘要，同时保留最近 4 轮完整消息
        for (int i = 1; i <= 9; i++) {
            messages.add(Msg.builder().role(MsgRole.USER).name("user").textContent("第" + i + "轮查询西湖周边").build());
            if (i == 1) {
                ToolResultBlock trb = ToolResultBlock.of("call-1", "amap_poi_search",
                        TextBlock.builder().text(longToolOutput).build());
                messages.add(Msg.builder().role(MsgRole.TOOL).name("tool").content(List.of(trb)).build());
            }
            messages.add(Msg.builder().role(MsgRole.ASSISTANT).name("assistant").textContent("第" + i + "轮结果：杭州西湖 120.15,30.25").build());
        }

        ModelCallInput input = new ModelCallInput(messages, List.of(), GenerateOptions.builder().build(), null);
        RuntimeContext runtimeContext = RuntimeContext.builder().sessionId("auto-compact-test").userId("1").build();
        ModelCallInput compacted = compactionPreparer.compactIfNeeded(runtimeContext, input);

        // 压缩后应为：1 条 system + 1 条 context_summary + 最近 4 轮（8 条）= 10 条
        assertThat(compacted.messages()).hasSize(10);
        assertThat(compacted.messages().get(1).getName()).isEqualTo("context_summary");
        assertThat(compacted.messages().get(1).getTextContent()).contains("早期历史对话压缩摘要");
    }

    @Test
    void shouldIsolateLongTermMemoriesAcrossUsersAndSupportDeduplicationAndRetrieval() throws Exception {
        AuthUser userA = registerAndGetUser("memA");
        AuthUser userB = registerAndGetUser("memB");

        // 用户 A 新增两条记忆（家庭地址 + 骑行偏好）
        MvcResult locRes = mockMvc.perform(post("/api/v1/memories")
                        .header("Authorization", "Bearer " + userA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "category": "LOCATION",
                                  "title": "家",
                                  "content": "杭州市西湖区文三路（120.1312,30.2789）",
                                  "tags": "家,回家,西湖区",
                                  "importance": 5
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        long memId = objectMapper.readTree(locRes.getResponse().getContentAsString()).get("id").asLong();

        // 同用户同分类同标题应覆盖更新而不是新增重复记录
        mockMvc.perform(post("/api/v1/memories")
                        .header("Authorization", "Bearer " + userA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "category": "LOCATION",
                                  "title": "家",
                                  "content": "杭州市西湖区文三路新址（120.1320,30.2795）",
                                  "tags": "家,回家",
                                  "importance": 5
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(memId))
                .andExpect(jsonPath("$.content").value("杭州市西湖区文三路新址（120.1320,30.2795）"));

        // 用户 B 列表为空，且越权修改/删除用户 A 记忆被 403 拦截
        mockMvc.perform(get("/api/v1/memories")
                        .header("Authorization", "Bearer " + userB.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(put("/api/v1/memories/" + memId)
                        .header("Authorization", "Bearer " + userB.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"FACT\",\"title\":\"篡改\",\"content\":\"非法修改\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/memories/" + memId)
                        .header("Authorization", "Bearer " + userB.token()))
                .andExpect(status().isForbidden());

        // 验证 MapMemoryTools 按 MapTurnContext.userId 严格隔离检索与受控写入
        MapTurnContext ctxA = new MapTurnContext(userA.userId(), "sess-a", null, null);
        MapTurnContext ctxB = new MapTurnContext(userB.userId(), "sess-b", null, null);

        var recalledA = mapMemoryTools.retrieveFromMemory("看看下班回家路线", ctxA);
        var recalledB = mapMemoryTools.retrieveFromMemory("看看下班回家路线", ctxB);
        // 相关性门控：普通寒暄不应误召回无关记忆浪费 Token
        var greetingRecallA = mapMemoryTools.retrieveFromMemory("你好呀", ctxA);

        assertThat(String.valueOf(recalledA.get("memories"))).contains("文三路新址");
        assertThat(recalledB.get("found")).isEqualTo(false);
        assertThat(greetingRecallA.get("found")).isEqualTo(false);

        // 验证通过 Agent 工具通道写入用户 B 偏好
        var saveRes = mapMemoryTools.recordToMemory("PREFERENCE", "通勤偏好", "平时优先骑行，避开高速", "骑行,通勤", 4, ctxB);
        assertThat(saveRes.get("saved")).isEqualTo(true);
        assertThat(userMemoryService.listMemories(userB.userId(), "PREFERENCE", null)).hasSize(1);
    }

    @Test
    void shouldLoadThreeBuiltInSkillsAndBuildAgentWithOverlaysPrompt() throws Exception {
        AuthUser user = registerAndGetUser("skilluser");

        MvcResult res = mockMvc.perform(get("/api/v1/skills")
                        .header("Authorization", "Bearer " + user.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode skills = objectMapper.readTree(res.getResponse().getContentAsString());
        assertThat(skills.isArray()).isTrue();
        assertThat(skills.size()).isEqualTo(3);

        List<String> names = new ArrayList<>();
        skills.forEach(node -> names.add(node.get("name").asText()));
        assertThat(names).containsExactlyInAnyOrder("trip-planner", "commute-comparator", "around-scout");
        assertThat(skillCatalogService.hasSkill("map-stylist")).isFalse();

        // 验证通过 AgentScope 2.1 原生 MiddlewareBase#onSystemPrompt 动态追加地图覆盖物、长期记忆与显式技能
        MapContextDto mapContext = MapContextDto.builder()
                .center(new MapContextDto.CenterDto(121.495316, 31.241910))
                .zoom(13.0)
                .overlays(MapContextDto.OverlaySummaryDto.builder()
                        .markers(List.of(MapContextDto.OverlayMarkerDto.builder()
                                .index(1).name("陆家嘴咖啡").lng(121.499).lat(31.242).address("世纪大道1号").build()))
                        .routes(List.of(MapContextDto.OverlayRouteDto.builder()
                                .mode("driving").origin("东方明珠塔").destination("上海虹桥站").summary("22公里 38分钟").build()))
                        .build())
                .build();

        MapTurnContext turnContext = new MapTurnContext(
                user.userId(), "sess-prompt-test", mapContext, null,
                "已确认起点为东方明珠塔", "commute-comparator", "- [LOCATION] 家：徐家汇"
        );
        RuntimeContext runtimeContext = RuntimeContext.builder()
                .sessionId("sess-prompt-test")
                .userId(String.valueOf(user.userId()))
                .put(MapTurnContext.class, turnContext)
                .build();

        String prompt = dynamicPromptMiddleware
                .onSystemPrompt(null, runtimeContext, promptProvider.getBaseSystemPrompt())
                .block();
        assertThat(prompt).contains("commute-comparator")
                .contains("已确认起点为东方明珠塔")
                .contains("陆家嘴咖啡")
                .contains("东方明珠塔 -> 上海虹桥站")
                .contains("[LOCATION] 家：徐家汇");

        // 验证单例 ReActAgent 全局复用（零重复反射注册工具）且支持槽位缓存清理
        ReActAgent agent1 = mapAgentFactory.getSharedAgent();
        ReActAgent agent2 = mapAgentFactory.getSharedAgent();
        assertThat(agent1).isNotNull().isSameAs(agent2);
        mapAgentFactory.evictSessionStateCache("sess-prompt-test", user.userId());
    }
}
