// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent;

import com.agentscopemap.agent.context.MapContextCompactionPreparer;
import com.agentscopemap.agent.middleware.MapDynamicPromptMiddleware;
import com.agentscopemap.config.LlmProperties;
import com.agentscopemap.config.MemoryProperties;
import com.agentscopemap.service.SkillCatalogService;
import com.agentscopemap.tool.amap.AmapGeocodeTools;
import com.agentscopemap.tool.amap.AmapPoiTools;
import com.agentscopemap.tool.amap.AmapRouteTools;
import com.agentscopemap.tool.amap.AmapWeatherTools;
import com.agentscopemap.tool.map.MapControlTools;
import com.agentscopemap.tool.memory.MapMemoryTools;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * AgentScope 2.1.0-beta2 智能体装配工厂（单例复用架构 + 有界内存状态驱逐 + 执行超时容错）。
 * <ul>
 *     <li>启动时一次性注册全部 18 个工具（12 高德 + 4 地图控制 + 2 长期记忆）到共享 {@link Toolkit}，
 *         并构建共享流式 {@link Model} 与单例 {@link ReActAgent}，避免每轮对话重复反射扫描工具；</li>
 *     <li>装配模型与工具级 {@link ExecutionConfig}（超时与指数退避重试），并定期驱逐空闲槽位的内存 {@code stateCache} 防止堆内存无界增长。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MapAgentFactory {

    /** 定时扫描空闲 stateCache 槽位的间隔（分钟） */
    private static final long EVICTION_SCAN_MINUTES = 5L;

    /** 工具英文名到前端展示中文名的映射表（用于 SSE tool_start 事件的 displayName 字段） */
    private static final Map<String, String> TOOL_DISPLAY_NAMES = Map.ofEntries(
            Map.entry("amap_geocode", "地理编码"),
            Map.entry("amap_regeocode", "逆地理编码"),
            Map.entry("amap_ip_location", "IP 定位"),
            Map.entry("amap_weather", "天气查询"),
            Map.entry("amap_poi_search", "POI 关键词搜索"),
            Map.entry("amap_around_search", "周边 POI 搜索"),
            Map.entry("amap_poi_detail", "POI 详情查询"),
            Map.entry("amap_driving", "驾车路径规划"),
            Map.entry("amap_walking", "步行路径规划"),
            Map.entry("amap_bicycling", "骑行路径规划"),
            Map.entry("amap_transit", "公交地铁规划"),
            Map.entry("amap_distance", "距离测算"),
            Map.entry("map_get_state", "读取地图视角"),
            Map.entry("map_get_style_summary", "读取图层样式"),
            Map.entry("map_update_state", "飞行定位/调整视角"),
            Map.entry("map_update_layer_style", "更新图层样式"),
            Map.entry("record_to_memory", "记录长期记忆"),
            Map.entry("retrieve_from_memory", "检索长期记忆"),
            Map.entry("load_skill", "加载地图技能"),
            Map.entry("load_skill_through_path", "加载地图技能")
    );

    private final LlmProperties llmProperties;
    private final MemoryProperties memoryProperties;
    private final MapAgentPromptProvider promptProvider;
    private final MapDynamicPromptMiddleware dynamicPromptMiddleware;
    private final HttpTransport agentScopeHttpTransport;
    private final AgentStateStore agentStateStore;
    private final MapContextCompactionPreparer compactionPreparer;
    private final SkillCatalogService skillCatalogService;
    private final AmapGeocodeTools amapGeocodeTools;
    private final AmapWeatherTools amapWeatherTools;
    private final AmapPoiTools amapPoiTools;
    private final AmapRouteTools amapRouteTools;
    private final MapControlTools mapControlTools;
    private final MapMemoryTools mapMemoryTools;
    @Qualifier("sseHeartbeatScheduler")
    private final TaskScheduler maintenanceScheduler;

    /** 活跃会话槽位访问时间戳追踪表（用于对单例 ReActAgent.stateCache 执行有界 LRU / 空闲驱逐） */
    private final ConcurrentHashMap<String, SlotAccess> slotAccessMap = new ConcurrentHashMap<>();

    private volatile Toolkit sharedToolkit;
    private volatile Model sharedModel;
    private volatile ReActAgent sharedAgent;
    private ScheduledFuture<?> evictionTask;

    /** 容器启动时预热共享 Toolkit、Model、单例 ReActAgent 并注册内存状态缓存定时驱逐任务 */
    @PostConstruct
    public void initSharedComponents() {
        this.sharedToolkit = buildToolkit();
        this.sharedModel = buildModel();
        this.sharedAgent = buildReActAgent(this.sharedModel, this.sharedToolkit);
        if (maintenanceScheduler != null) {
            Duration scanInterval = Duration.ofMinutes(EVICTION_SCAN_MINUTES);
            this.evictionTask = maintenanceScheduler.scheduleAtFixedRate(
                    this::evictIdleSessionCaches,
                    Instant.now().plus(scanInterval),
                    scanInterval
            );
        }
        log.info("Initialized singleton ReActAgent with {} registered tools (modelTimeout={}s, maxAttempts={}, stateCacheMax={})",
                this.sharedToolkit.getToolNames().size(),
                llmProperties.getModelTimeoutSeconds(),
                llmProperties.getModelMaxAttempts(),
                llmProperties.getStateCacheMaxEntries());
    }

    /** 容器关闭时停止驱逐调度并释放单例 ReActAgent 持有的内部资源 */
    @PreDestroy
    public void closeSharedAgent() {
        if (this.evictionTask != null) {
            this.evictionTask.cancel(false);
        }
        slotAccessMap.clear();
        if (this.sharedAgent != null) {
            try {
                this.sharedAgent.close();
            } catch (Exception ex) {
                log.debug("Ignoring error closing singleton ReActAgent: {}", ex.getMessage());
            }
        }
    }

    /** 获取全局复用的共享工具集（18 个高德/地图控制/长期记忆工具） */
    public Toolkit getSharedToolkit() {
        if (sharedToolkit == null) {
            sharedToolkit = buildToolkit();
        }
        return sharedToolkit;
    }

    /** 获取全局复用的共享流式大模型实例 */
    public Model getSharedModel() {
        if (sharedModel == null) {
            sharedModel = buildModel();
        }
        return sharedModel;
    }

    /** 获取全局复用的单例 ReActAgent（每轮通过 RuntimeContext 隔离会话状态、动态提示词与技能过滤） */
    public ReActAgent getSharedAgent() {
        if (sharedAgent == null) {
            sharedAgent = buildReActAgent(getSharedModel(), getSharedToolkit());
        }
        return sharedAgent;
    }

    /**
     * 记录会话槽位活跃时间；若活跃槽位数超出配置上限，立即淘汰最久未访问的 20% 槽位缓存。
     * （仅清理 JVM 内存 stateCache，PostgreSQL 持久化状态不受影响，冷会话下次自动回载。）
     */
    public void recordSessionAccess(String sessionId, Long userId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        slotAccessMap.put(sessionId, new SlotAccess(sessionId, userId, Instant.now()));
        int maxEntries = Math.max(20, llmProperties.getStateCacheMaxEntries());
        if (slotAccessMap.size() > maxEntries) {
            int evictCount = Math.max(1, maxEntries / 5);
            List<SlotAccess> victims = slotAccessMap.values().stream()
                    .sorted(Comparator.comparing(SlotAccess::lastAccessed))
                    .limit(evictCount)
                    .toList();
            for (SlotAccess victim : victims) {
                evictSessionStateCache(victim.sessionId(), victim.userId());
            }
            log.debug("Evicted {} LRU session state caches (remaining={})", victims.size(), slotAccessMap.size());
        }
    }

    /** 定时扫描并驱逐空闲超过 {@code llm.state-cache-idle-minutes} 的内存状态缓存 */
    public void evictIdleSessionCaches() {
        int idleMinutes = Math.max(1, llmProperties.getStateCacheIdleMinutes());
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(idleMinutes));
        List<SlotAccess> expired = slotAccessMap.values().stream()
                .filter(s -> s.lastAccessed().isBefore(cutoff))
                .toList();
        for (SlotAccess entry : expired) {
            evictSessionStateCache(entry.sessionId(), entry.userId());
        }
        if (!expired.isEmpty()) {
            log.debug("Evicted {} idle session state caches (idle>{}m)", expired.size(), idleMinutes);
        }
    }

    /**
     * 清除单例 ReActAgent 内存中对应会话的槽位状态缓存。
     * 在删除会话、手动压缩上下文或空闲驱逐时调用，防止内存 stateCache 无限增长或返回旧记录。
     */
    public void evictSessionStateCache(String sessionId, Long userId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        slotAccessMap.remove(sessionId);
        if (sharedAgent == null) {
            return;
        }
        try {
            sharedAgent.clearStateCache(sessionId, "primary");
            if (userId != null) {
                sharedAgent.clearStateCache(sessionId, String.valueOf(userId));
            }
        } catch (Exception ex) {
            log.debug("Ignoring ReActAgent stateCache eviction error for session {}: {}", sessionId, ex.getMessage());
        }
    }

    /** 构造并注册所有高德查询、地图控制与长期记忆工具 */
    public Toolkit buildToolkit() {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(amapGeocodeTools);
        toolkit.registerTool(amapWeatherTools);
        toolkit.registerTool(amapPoiTools);
        toolkit.registerTool(amapRouteTools);
        toolkit.registerTool(mapControlTools);
        if (memoryProperties.isEnabled()) {
            toolkit.registerTool(mapMemoryTools);
        }
        return toolkit;
    }

    /** 根据 {@code llm.provider} 配置构建流式大模型实例（支持 dashscope 原生与 openai 兼容协议） */
    private Model buildModel() {
        GenerateOptions options = GenerateOptions.builder()
                .temperature(llmProperties.getTemperature())
                .maxTokens(llmProperties.getMaxTokens())
                .stream(true)
                .build();

        if ("dashscope".equalsIgnoreCase(llmProperties.getProvider())) {
            DashScopeChatModel.Builder builder = DashScopeChatModel.builder()
                    .apiKey(llmProperties.getApiKey())
                    .modelName(llmProperties.getModel())
                    .stream(true)
                    .enableThinking(llmProperties.isEnableThinking())
                    .defaultOptions(options)
                    .httpTransport(agentScopeHttpTransport);
            if (llmProperties.getBaseUrl() != null && !llmProperties.getBaseUrl().isBlank()) {
                builder.baseUrl(llmProperties.getBaseUrl().trim());
            }
            return builder.build();
        }

        OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                .apiKey(llmProperties.getApiKey())
                .modelName(llmProperties.getModel())
                .stream(true)
                .generateOptions(options)
                .httpTransport(agentScopeHttpTransport);
        if (llmProperties.getBaseUrl() != null && !llmProperties.getBaseUrl().isBlank()) {
            builder.baseUrl(llmProperties.getBaseUrl().trim());
        }
        return builder.build();
    }

    /**
     * 装配单例 ReActAgent（含模型/工具级超时与指数退避重试容错）：
     * <ul>
     *     <li>静态系统提示词：{@link MapAgentPromptProvider#getBaseSystemPrompt()}；</li>
     *     <li>动态提示词中间件：{@link MapDynamicPromptMiddleware}（通过 {@code onSystemPrompt} 追加每轮地图/记忆/摘要）；</li>
     *     <li>上下文压缩：{@link MapContextCompactionPreparer} + {@link AgentStateStore}；</li>
     *     <li>执行容错：{@link ExecutionConfig} 为模型调用配置超时与退避重试、为工具执行配置超时保护；</li>
     *     <li>技能系统：挂载 {@link SkillCatalogService} 仓库，开启按需动态激活（支持 RuntimeContext 传入 {@code SkillFilter}）并禁用代码执行。</li>
     * </ul>
     */
    private ReActAgent buildReActAgent(Model model, Toolkit toolkit) {
        ExecutionConfig modelExecConfig = ExecutionConfig.builder()
                .timeout(Duration.ofSeconds(Math.max(10, llmProperties.getModelTimeoutSeconds())))
                .maxAttempts(Math.max(1, llmProperties.getModelMaxAttempts()))
                .initialBackoff(Duration.ofSeconds(1))
                .maxBackoff(Duration.ofSeconds(8))
                .backoffMultiplier(2.0)
                .build();

        ExecutionConfig toolExecConfig = ExecutionConfig.builder()
                .timeout(Duration.ofSeconds(Math.max(5, llmProperties.getToolTimeoutSeconds())))
                .maxAttempts(Math.max(1, llmProperties.getToolMaxAttempts()))
                .build();

        ReActAgent.Builder builder = ReActAgent.builder()
                .name("AgentScopeMap")
                .sysPrompt(promptProvider.getBaseSystemPrompt())
                .model(model)
                .toolkit(toolkit)
                .maxIters(Math.max(1, llmProperties.getMaxIters()))
                .modelExecutionConfig(modelExecConfig)
                .toolExecutionConfig(toolExecConfig)
                .stateStore(agentStateStore)
                .middleware(dynamicPromptMiddleware)
                .modelRequestPreparer(compactionPreparer)
                .skillCodeExecutionEnabled(false);

        if (skillCatalogService.isEnabled()) {
            builder.skillRepositories(skillCatalogService.getSkillRepositories())
                    .dynamicSkillsEnabled(true);
        }

        return builder.build();
    }

    /** 根据工具英文名查询面向前端展示的中文名称，未命中时原样回退 */
    public static String displayNameOf(String toolName) {
        return TOOL_DISPLAY_NAMES.getOrDefault(toolName, toolName);
    }

    /** 活跃会话槽位访问记录 */
    private record SlotAccess(String sessionId, Long userId, Instant lastAccessed) {
    }
}
