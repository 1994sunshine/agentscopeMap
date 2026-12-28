// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.common.BusinessException;
import com.agentscopemap.common.ErrorCode;
import com.agentscopemap.config.ContextProperties;
import com.agentscopemap.config.LlmProperties;
import com.agentscopemap.domain.dto.ChatStreamRequest;
import com.agentscopemap.domain.entity.ChatMessage;
import com.agentscopemap.domain.entity.ChatSession;
import com.agentscopemap.domain.enums.SessionStatus;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.metrics.AgentMapMetrics;
import com.agentscopemap.service.ArtifactCacheService;
import com.agentscopemap.service.RateLimitService;
import com.agentscopemap.service.SessionService;
import com.agentscopemap.service.SkillCatalogService;
import com.agentscopemap.service.UserMemoryService;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.AgentRun;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallDeltaEvent;
import io.agentscope.core.event.ToolCallEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.skill.SkillFilter;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 地图智能体核心编排服务。
 * 基于 Java 21 虚拟线程调度单例 {@link ReActAgent} 的流式推理，
 * 通过 AgentScope 2.1 {@link RuntimeContext} 透传每轮上下文与 {@link SkillFilter}，
 * 支持单机与 Redis Pub/Sub 集群跨实例中止、启动僵尸状态自愈、中断半截成果落库以及服务端精确工具耗时上报。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MapAgentService {

    /** 集群跨实例广播取消信号的 Redis Pub/Sub 频道名 */
    public static final String REDIS_CANCEL_CHANNEL = "agentscopemap:chat:cancel";

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final MapAgentFactory agentFactory;
    private final SessionService sessionService;
    private final UserMemoryService userMemoryService;
    private final SkillCatalogService skillCatalogService;
    private final ArtifactCacheService artifactCacheService;
    private final RateLimitService rateLimitService;
    private final LlmProperties llmProperties;
    private final ContextProperties contextProperties;
    private final AgentMapMetrics metrics;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    @Qualifier("sseHeartbeatScheduler")
    private final TaskScheduler sseHeartbeatScheduler;
    @Qualifier("agentVirtualExecutor")
    private final AsyncTaskExecutor agentVirtualExecutor;

    /** 是否启用 Redis（关闭时集群取消广播自动退化为纯单机模式） */
    @Value("${app.redis.enabled:true}")
    private boolean redisEnabled;

    /** SSE 连接超时时间（毫秒，默认 300s） */
    @Value("${app.sse.timeout-ms:300000}")
    private long sseTimeoutMs;

    /** SSE 定时心跳间隔（秒，默认 15s） */
    @Value("${app.sse.heartbeat-interval-seconds:15}")
    private long heartbeatIntervalSeconds;

    /** 单条地图动作触发 Redis/内存产物外置的字节阈值（默认 200KB） */
    @Value("${app.sse.artifact-offload-bytes:204800}")
    private int artifactOffloadBytes;

    /** 当前运行中的会话句柄表（sessionId -> 句柄），用于支持 POST /chat/{sessionId}/cancel 即时中止 */
    private final ConcurrentHashMap<String, ActiveRunHandle> activeRuns = new ConcurrentHashMap<>();

    /** 初始化时将当前活跃 SSE 会话数注册为 Prometheus Gauge 指标 */
    @PostConstruct
    public void initMetrics() {
        metrics.registerActiveSseGauge(activeRuns::size);
    }

    /** 应用启动就绪后自愈：将上次异常重启遗留的 RUNNING 僵尸会话批量复位为 IDLE */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverOrphanedSessionsOnStartup() {
        try {
            int recovered = sessionService.resetOrphanedRunningSessions();
            if (recovered > 0) {
                log.info("Recovered {} orphaned RUNNING chat session(s) back to IDLE on startup", recovered);
            }
        } catch (Exception ex) {
            log.warn("Failed to recover orphaned RUNNING sessions on startup: {}", ex.getMessage());
        }
    }

    /**
     * 发起一轮新的流式对话：在 HTTP 请求线程校验单用户限流与会话归属、持久化用户消息并更新地图快照后，
     * 在虚拟线程中启动 ReAct 推理。
     */
    public SseEmitter streamChat(Long userId, ChatStreamRequest request) {
        // 1. 单用户每分钟对话限流校验，并获取或自动创建归属当前用户的会话
        rateLimitService.checkChatRateLimit(userId);
        ChatSession session = sessionService.getOrCreateSession(userId, request.getSessionId(), request.getMessage());
        String sessionId = session.getId();

        // 2. 校验单会话最大轮次硬上限（默认 15 轮），超限时拒绝继续并引导前端新建会话
        int currentTurns = session.getTurnCount() != null ? session.getTurnCount() : 0;
        int maxTurns = Math.max(1, contextProperties.getMaxTurns());
        if (currentTurns >= maxTurns) {
            metrics.recordChatTurn("turn_limit");
            throw new BusinessException(
                    ErrorCode.SESSION_TURN_LIMIT_EXCEEDED,
                    "当前会话已达 " + maxTurns + " 轮上限，请新建会话继续（长期记忆会自动保留）"
            );
        }

        // 3. 若同一会话已有未结束的旧任务，先主动中止旧任务，杜绝并发竞态与孤儿任务
        cancelActiveHandleSilently(sessionId, "已发起新一轮对话，自动中止上一轮未完成任务");

        // 4. 在启动异步推理前先落库最新地图视口快照、将状态置为 RUNNING 并持久化本轮用户消息
        sessionService.updateSessionMapContext(sessionId, request.getMapContext());
        sessionService.updateSessionStatus(sessionId, SessionStatus.RUNNING.name());
        sessionService.saveMessage(sessionId, "user", request.getMessage(), null, null, null, null);

        // 5. 创建 SseEmitter 与事件桥接器（含定时心跳、大产物外置与断连感知），交由 Java 21 虚拟线程异步执行
        SseEmitter emitter = new SseEmitter(sseTimeoutMs);
        StreamEventBridge bridge = new StreamEventBridge(
                sessionId, userId, emitter, objectMapper, artifactCacheService,
                artifactOffloadBytes, heartbeatIntervalSeconds,
                sseHeartbeatScheduler, agentVirtualExecutor
        );

        agentVirtualExecutor.execute(() -> executeAgentTurn(userId, sessionId, request, bridge));
        return emitter;
    }

    /**
     * 主动中止当前用户拥有的指定会话正在运行的 ReAct 流式任务并释放 SSE 连接。
     * 优先中止本机句柄；若本机未命中且会话处于 RUNNING 状态并启用了 Redis，则通过 Pub/Sub 广播跨实例取消信号。
     *
     * @return 若本机或远程广播已触发取消则返回 {@code true}
     */
    public boolean cancelRun(Long userId, String sessionId) {
        ChatSession session = sessionService.requireOwnedSession(userId, sessionId);
        if (cancelActiveHandleSilently(sessionId, "已中止当前对话任务")) {
            return true;
        }
        // 多实例场景：当前节点未持有该会话 SSE，若数据库状态仍为 RUNNING 则向 Redis 频道广播取消信号
        if (redisEnabled && SessionStatus.RUNNING.name().equalsIgnoreCase(session.getStatus())) {
            StringRedisTemplate template = redisTemplateProvider.getIfAvailable();
            if (template != null) {
                try {
                    template.convertAndSend(REDIS_CANCEL_CHANNEL, sessionId);
                    log.info("Published cluster cancel signal to Redis channel {} for session {}", REDIS_CANCEL_CHANNEL, sessionId);
                    return true;
                } catch (Exception ex) {
                    log.warn("Failed to publish cluster cancel signal for session {}: {}", sessionId, ex.getMessage());
                }
            }
        }
        return false;
    }

    /** 接收来自 Redis Pub/Sub 频道的跨实例取消信号并中止本机匹配句柄 */
    public void handleRemoteCancelSignal(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        cancelActiveHandleSilently(sessionId, "已中止当前对话任务");
    }

    /** 中止并清理指定会话的活跃任务句柄 */
    private boolean cancelActiveHandleSilently(String sessionId, String reason) {
        ActiveRunHandle handle = activeRuns.remove(sessionId);
        if (handle == null) {
            return false;
        }
        log.info("Cancelling active agent run for session {}: {}", sessionId, reason);
        try {
            if (handle.agentRun() != null) {
                handle.agentRun().cancel();
            }
        } catch (Exception ex) {
            log.debug("Error cancelling AgentRun for session {}: {}", sessionId, ex.getMessage());
        }
        handle.bridge().emitError("CANCELLED", reason);
        handle.bridge().complete();
        sessionService.updateSessionStatus(sessionId, SessionStatus.IDLE.name());
        metrics.recordChatTurn("cancelled");
        return true;
    }

    /**
     * 在虚拟线程中执行单轮 AgentScope ReAct 推理。
     * 复用单例 {@link ReActAgent}，通过 {@link RuntimeContext} 注入每轮专属 {@link MapTurnContext}
     * 与可选 {@link SkillFilter}，完成后持久化助手消息与地图动作快照。
     */
    private void executeAgentTurn(Long userId, String sessionId, ChatStreamRequest request, StreamEventBridge bridge) {
        // 1. 注入日志 MDC 上下文（traceId/userId/sessionId），便于按单次请求串联全链路日志
        String traceId = UUID.randomUUID().toString().substring(0, 8);
        MDC.put("userId", String.valueOf(userId));
        MDC.put("sessionId", sessionId);
        MDC.put("traceId", traceId);

        ActiveRunHandle currentHandle = null;
        long startNanos = System.nanoTime();
        String outcome = "error";
        try {
            // 2. 前置检查大模型 API Key，未配置时直接通过 SSE 返回友好提示
            if (llmProperties.getApiKey() == null || llmProperties.getApiKey().isBlank()
                    || "your-llm-api-key-here".equals(llmProperties.getApiKey())) {
                outcome = "not_configured";
                bridge.emitError(ErrorCode.LLM_NOT_CONFIGURED.getCode(),
                        "尚未配置有效的大模型 API Key，请设置环境变量 LLM_API_KEY 或配置 application-local.yml");
                sessionService.updateSessionStatus(sessionId, SessionStatus.IDLE.name());
                bridge.complete();
                return;
            }

            // 3. 拉取历史压缩摘要与当前用户相关长期记忆，并校验前端是否显式指定内置技能
            String contextSummary = sessionService.getContextSummary(sessionId);
            String recalledMemories = userMemoryService.retrieveFormattedMemories(userId, request.getMessage());
            String validSkill = skillCatalogService.hasSkill(request.getSkillName())
                    ? request.getSkillName().trim()
                    : null;

            // 4. 构造 AgentScope RuntimeContext：
            //    - MapTurnContext 供 MapDynamicPromptMiddleware（onSystemPrompt）与所有 @Tool 读取本轮动态上下文
            //    - 若用户指定了技能，通过原生 SkillFilter.only(...) 在框架层过滤可见技能
            MapTurnContext turnContext = new MapTurnContext(
                    userId, sessionId, request.getMapContext(), bridge,
                    contextSummary, validSkill, recalledMemories
            );
            RuntimeContext.Builder ctxBuilder = RuntimeContext.builder()
                    .sessionId(sessionId)
                    .userId(String.valueOf(userId))
                    .threadId("primary")
                    .put(MapTurnContext.class, turnContext);
            if (validSkill != null) {
                ctxBuilder.put(SkillFilter.class, SkillFilter.only(validSkill));
            }
            RuntimeContext runtimeContext = ctxBuilder.build();

            Msg userMsg = Msg.builder()
                    .role(MsgRole.USER)
                    .name("user")
                    .textContent(request.getMessage())
                    .build();

            // 5. 获取全局复用的单例 ReActAgent，预备本轮流式运行句柄并登记到 activeRuns
            ReActAgent agent = agentFactory.getSharedAgent();
            AgentRun<AgentEvent> run = agent.prepareRun(List.of(userMsg), runtimeContext);
            currentHandle = new ActiveRunHandle(run, bridge);
            ActiveRunHandle displaced = activeRuns.put(sessionId, currentHandle);
            if (displaced != null && displaced != currentHandle) {
                try {
                    if (displaced.agentRun() != null) {
                        displaced.agentRun().cancel();
                    }
                } catch (Exception ex) {
                    log.debug("Ignoring error while cancelling displaced run for session {}: {}", sessionId, ex.getMessage());
                }
                displaced.bridge().complete();
            }

            // 6. 绑定客户端异常断连回调：用户关页或断网时主动取消后台 ReAct 推理，避免继续消耗大模型/高德配额
            final ActiveRunHandle handleRef = currentHandle;
            bridge.setOnDisconnect(() -> {
                log.info("SSE client disconnected mid-stream for session {}, cancelling AgentRun", sessionId);
                try {
                    run.cancel();
                } catch (Exception ex) {
                    log.debug("Error cancelling AgentRun on disconnect: {}", ex.getMessage());
                }
                if (activeRuns.remove(sessionId, handleRef)) {
                    sessionService.updateSessionStatus(sessionId, SessionStatus.IDLE.name());
                }
            });

            // 7. 阻塞消费本轮 ReAct 响应式事件流（运行在虚拟线程，不占用 Tomcat 工作线程），逐事件转推 SSE
            TurnAccumulator acc = new TurnAccumulator();
            run.stream()
                    .doOnNext(event -> handleAgentEvent(event, bridge, acc))
                    .blockLast();

            // 若流在执行期间已被用户主动取消或断连关闭：若已有半截正文或地图动作则保存部分成果（不递增轮次），避免孤立用户消息与刷新丢图
            if (bridge.isClosed()) {
                outcome = "cancelled";
                persistPartialCancelledReplyIfAny(sessionId, acc, bridge);
                return;
            }

            // 8. 流式推理正常结束：上报 Token 指标、落库助手消息（正文/思考/工具记录/地图动作快照）、递增轮次并下发 done 事件
            Map<String, Object> usage = acc.toUsageMap();
            metrics.recordTokenUsage(usage);
            String finalText = acc.textBuilder.toString();
            ChatMessage saved = sessionService.saveMessage(
                    sessionId, "assistant", finalText,
                    acc.reasoningOrNull(), acc.toolCallRecords, bridge.getRecordedMapActions(), usage
            );
            sessionService.incrementTurnCount(sessionId);
            sessionService.updateSessionStatus(sessionId, SessionStatus.IDLE.name());
            bridge.emitDone(String.valueOf(saved.getId()), usage);
            outcome = "success";
        } catch (BusinessException ex) {
            log.warn("Business exception during agent turn: {}", ex.getMessage());
            bridge.emitError(ex.getErrorCode().getCode(), ex.getMessage());
            sessionService.updateSessionStatus(sessionId, SessionStatus.IDLE.name());
        } catch (Exception | LinkageError ex) {
            log.error("Agent execution failed for session {}", sessionId, ex);
            bridge.emitError(ErrorCode.AGENT_EXECUTION_ERROR.getCode(), "智能体执行异常，请稍后重试");
            sessionService.updateSessionStatus(sessionId, SessionStatus.IDLE.name());
        } finally {
            // 统一记录本轮结果与耗时指标、登记会话槽位活跃时间（供有界 stateCache 驱逐）、清理句柄、关闭 SSE 并清空 MDC
            metrics.recordChatTurn(outcome);
            metrics.recordChatTurnDuration(System.nanoTime() - startNanos, outcome);
            agentFactory.recordSessionAccess(sessionId, userId);
            if (currentHandle != null) {
                activeRuns.remove(sessionId, currentHandle);
            }
            bridge.complete();
            MDC.clear();
        }
    }

    /** 中断或断连时，若已产出部分正文或地图渲染动作，则持久化带中止标记的助手消息以保持前后端状态一致 */
    private void persistPartialCancelledReplyIfAny(String sessionId, TurnAccumulator acc, StreamEventBridge bridge) {
        List<MapActionPayload> recordedActions = bridge.getRecordedMapActions();
        boolean hasPartialText = !acc.textBuilder.isEmpty();
        boolean hasPartialActions = !recordedActions.isEmpty();
        if (!hasPartialText && !hasPartialActions) {
            return;
        }
        String partialContent = hasPartialText
                ? acc.textBuilder + "\n\n（已中止生成）"
                : "（已中止生成，以下保留中断前已渲染的地图图层）";
        try {
            sessionService.saveMessage(
                    sessionId, "assistant", partialContent,
                    acc.reasoningOrNull(), acc.toolCallRecords, recordedActions, acc.toUsageMap()
            );
        } catch (Exception ex) {
            log.debug("Failed to persist partial cancelled message for session {}: {}", sessionId, ex.getMessage());
        }
    }

    /**
     * 将 AgentScope 2.1 的细分流式事件逐一映射为前后端约定的 SSE 事件，并累积消息内容、工具耗时与 Token 消耗。
     */
    private void handleAgentEvent(AgentEvent event, StreamEventBridge bridge, TurnAccumulator acc) {
        if (event == null || bridge.isClosed()) {
            return;
        }
        if (event instanceof ThinkingBlockDeltaEvent e) {
            acc.thinkingBuilder.append(e.getDelta());
            bridge.emitThinking(e.getDelta());
        } else if (event instanceof TextBlockDeltaEvent e) {
            acc.textBuilder.append(e.getDelta());
            bridge.emitTextDelta(e.getDelta());
        } else if (event instanceof ToolCallStartEvent e) {
            acc.toolArgBuffers.put(e.getToolCallId(), new StringBuilder());
            acc.toolNames.put(e.getToolCallId(), e.getToolCallName());
        } else if (event instanceof ToolCallDeltaEvent e) {
            acc.toolArgBuffers.computeIfAbsent(e.getToolCallId(), k -> new StringBuilder()).append(e.getDelta());
        } else if (event instanceof ToolCallEndEvent e) {
            // 工具入参解析完毕、即将开始执行：记录开始纳秒时间戳用于计算精确工具耗时
            String rawArgs = acc.toolArgBuffers.getOrDefault(e.getToolCallId(), new StringBuilder()).toString();
            Object parsedArgs = parseJsonLenient(rawArgs);
            String toolName = e.getToolCallName();
            acc.toolStartNanos.put(e.getToolCallId(), System.nanoTime());
            bridge.emitToolStart(e.getToolCallId(), toolName, MapAgentFactory.displayNameOf(toolName), parsedArgs);

            Map<String, Object> record = new LinkedHashMap<>();
            record.put("toolCallId", e.getToolCallId());
            record.put("toolName", toolName);
            record.put("displayName", MapAgentFactory.displayNameOf(toolName));
            record.put("args", parsedArgs);
            acc.toolRecordsById.put(e.getToolCallId(), record);
            acc.toolCallRecords.add(record);
        } else if (event instanceof ToolResultTextDeltaEvent e) {
            acc.toolResultBuffers.computeIfAbsent(e.getToolCallId(), k -> new StringBuilder()).append(e.getDelta());
        } else if (event instanceof ToolResultEndEvent e) {
            // 工具执行结束：计算精确毫秒耗时、上报指标、下发携带 durationMs 的 tool_result 并回填落库记录
            String rawOut = acc.toolResultBuffers.getOrDefault(e.getToolCallId(), new StringBuilder()).toString();
            boolean success = e.getState() == ToolResultState.SUCCESS;
            Long startNanos = acc.toolStartNanos.remove(e.getToolCallId());
            Long durationMs = startNanos != null ? Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L) : null;
            metrics.recordToolCall(e.getToolCallName(), success);
            String summary = summarizeToolOutput(e.getToolCallName(), e.getState(), rawOut);
            bridge.emitToolResult(e.getToolCallId(), e.getToolCallName(), success, summary, durationMs);
            Map<String, Object> rec = acc.toolRecordsById.get(e.getToolCallId());
            if (rec != null) {
                rec.put("success", success);
                rec.put("summary", summary);
                if (durationMs != null) {
                    rec.put("durationMs", durationMs);
                }
            }
        } else if (event instanceof ModelCallEndEvent e) {
            ChatUsage usage = e.getUsage();
            if (usage != null) {
                acc.promptTokens.addAndGet(usage.getInputTokens());
                acc.completionTokens.addAndGet(usage.getOutputTokens());
            }
        } else if (event instanceof ExceedMaxItersEvent) {
            String note = "\n\n（已达到单轮最大工具推理步数上限，以上为当前已汇总结果。）";
            acc.textBuilder.append(note);
            bridge.emitTextDelta(note);
        }
    }

    /** 宽松解析工具调用入参 JSON：解析失败时回退为包含原始文本的 Map，避免异常中断流式推送 */
    private Object parseJsonLenient(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(raw, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of("raw", raw);
        }
    }

    /** 将工具执行原始输出规整为适合前端卡片展示的短摘要文本 */
    private String summarizeToolOutput(String toolName, ToolResultState state, String rawOut) {
        if (state == ToolResultState.ERROR) {
            return rawOut != null && !rawOut.isBlank() ? truncate(rawOut, 180) : "工具执行失败";
        }
        if (rawOut == null || rawOut.isBlank()) {
            return MapAgentFactory.displayNameOf(toolName) + "执行完成";
        }
        return truncate(rawOut.replaceAll("\\s+", " ").trim(), 160);
    }

    /** 截断过长字符串并拼接省略号，防止单条工具摘要撑爆前端卡片 */
    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /** 运行中任务句柄，持有底层 AgentRun 以便随时取消 */
    private record ActiveRunHandle(AgentRun<AgentEvent> agentRun, StreamEventBridge bridge) {
    }

    /** 单轮推理内容、工具耗时与指标累积器，用于流结束后的消息落库与 done 事件回传 */
    private static class TurnAccumulator {
        final StringBuilder thinkingBuilder = new StringBuilder();
        final StringBuilder textBuilder = new StringBuilder();
        final Map<String, StringBuilder> toolArgBuffers = new ConcurrentHashMap<>();
        final Map<String, StringBuilder> toolResultBuffers = new ConcurrentHashMap<>();
        final Map<String, String> toolNames = new ConcurrentHashMap<>();
        final Map<String, Long> toolStartNanos = new ConcurrentHashMap<>();
        final Map<String, Map<String, Object>> toolRecordsById = new ConcurrentHashMap<>();
        final List<Map<String, Object>> toolCallRecords = new ArrayList<>();
        final AtomicInteger promptTokens = new AtomicInteger(0);
        final AtomicInteger completionTokens = new AtomicInteger(0);

        String reasoningOrNull() {
            return thinkingBuilder.isEmpty() ? null : thinkingBuilder.toString();
        }

        Map<String, Object> toUsageMap() {
            int p = promptTokens.get();
            int c = completionTokens.get();
            if (p == 0 && c == 0) {
                return Map.of();
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("promptTokens", p);
            m.put("completionTokens", c);
            m.put("totalTokens", p + c);
            return m;
        }
    }
}
