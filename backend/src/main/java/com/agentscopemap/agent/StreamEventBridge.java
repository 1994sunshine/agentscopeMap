// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentscopemap.domain.event.MapActionPayload;
import com.agentscopemap.domain.event.MapActionType;
import com.agentscopemap.domain.event.SseEventType;
import com.agentscopemap.service.ArtifactCacheService;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 线程安全的 SSE 事件桥接器。
 * 负责将 AgentScope 推理事件与工具侧产生的地图指令转换为前后端统一的 SSE 协议帧，
 * 同时提供定时心跳保活、地图动作快照记录（用于历史会话回放）以及超大 GeoJSON 产物自动外置（>200KB 转 LOAD_ARTIFACT）。
 */
@Slf4j
public class StreamEventBridge implements AutoCloseable {

    private static final int DEFAULT_ARTIFACT_OFFLOAD_BYTES = 204800;

    @Getter
    private final String sessionId;
    /** 归属用户 ID（用于超大 GeoJSON 外置产物缓存的用户级隔离） */
    private final Long ownerUserId;
    private final SseEmitter emitter;
    private final ObjectMapper objectMapper;
    private final ArtifactCacheService artifactCacheService;
    private final Executor disconnectExecutor;

    /** 单条 map_action 触发产物外置缓存的字节阈值（默认 200KB） */
    private final int artifactOffloadBytes;

    /** 本轮已下发的所有地图动作列表，对话结束后持久化至 chat_message.map_actions */
    private final List<MapActionPayload> recordedMapActions = Collections.synchronizedList(new ArrayList<>());

    /** 连接关闭标记，保证幂等关闭并阻止已断开后继续写入 */
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /** 异常断连回调只触发一次的幂等守卫 */
    private final AtomicBoolean disconnectNotified = new AtomicBoolean(false);

    /** 客户端异常断连（关页/断网/超时）时的回调，用于主动取消后台 AgentRun 避免浪费 Token */
    private volatile Runnable onDisconnect;

    /** 串行化 SSE 写入锁，避免心跳线程与业务虚拟线程并发写同一 SseEmitter */
    private final Object sendLock = new Object();
    private ScheduledFuture<?> heartbeatFuture;

    /** 便捷构造器（供单元测试或免心跳场景使用） */
    public StreamEventBridge(
            String sessionId,
            SseEmitter emitter,
            ObjectMapper objectMapper,
            ArtifactCacheService artifactCacheService,
            int artifactOffloadBytes,
            long heartbeatIntervalSeconds
    ) {
        this(sessionId, null, emitter, objectMapper, artifactCacheService, artifactOffloadBytes, heartbeatIntervalSeconds, null, null);
    }

    public StreamEventBridge(
            String sessionId,
            Long ownerUserId,
            SseEmitter emitter,
            ObjectMapper objectMapper,
            ArtifactCacheService artifactCacheService,
            int artifactOffloadBytes,
            long heartbeatIntervalSeconds,
            TaskScheduler heartbeatScheduler,
            Executor disconnectExecutor
    ) {
        this.sessionId = sessionId;
        this.ownerUserId = ownerUserId;
        this.emitter = emitter;
        this.objectMapper = objectMapper;
        this.artifactCacheService = artifactCacheService;
        this.disconnectExecutor = disconnectExecutor;
        this.artifactOffloadBytes = artifactOffloadBytes > 0 ? artifactOffloadBytes : DEFAULT_ARTIFACT_OFFLOAD_BYTES;

        this.emitter.onCompletion(this::markClosed);
        this.emitter.onTimeout(this::markDisconnected);
        this.emitter.onError(ex -> markDisconnected());

        if (heartbeatIntervalSeconds > 0 && heartbeatScheduler != null) {
            Duration interval = Duration.ofSeconds(heartbeatIntervalSeconds);
            this.heartbeatFuture = heartbeatScheduler.scheduleAtFixedRate(
                    this::sendHeartbeat,
                    Instant.now().plus(interval),
                    interval
            );
        }
    }

    /** 推送深度思考过程分片（event: thinking） */
    public void emitThinking(String delta) {
        if (delta == null || delta.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        data.put("delta", delta);
        send(SseEventType.THINKING, data);
    }

    /** 推送助手正文流式分片（event: text_delta） */
    public void emitTextDelta(String delta) {
        if (delta == null || delta.isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        data.put("delta", delta);
        send(SseEventType.TEXT_DELTA, data);
    }

    /** 推送工具开始调用通知（event: tool_start） */
    public void emitToolStart(String toolCallId, String toolName, String displayName, Object args) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("toolCallId", toolCallId);
        data.put("toolName", toolName);
        data.put("displayName", displayName);
        data.put("args", args != null ? args : Map.of());
        send(SseEventType.TOOL_START, data);
    }

    /** 推送工具执行结果摘要（event: tool_result，不含耗时兼容重载） */
    public void emitToolResult(String toolCallId, String toolName, boolean success, String summary) {
        emitToolResult(toolCallId, toolName, success, summary, null);
    }

    /** 推送工具执行结果摘要与服务端精确执行耗时（event: tool_result） */
    public void emitToolResult(String toolCallId, String toolName, boolean success, String summary, Long durationMs) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("toolCallId", toolCallId);
        data.put("toolName", toolName);
        data.put("success", success);
        data.put("summary", summary != null ? summary : "");
        if (durationMs != null && durationMs >= 0) {
            data.put("durationMs", durationMs);
        }
        send(SseEventType.TOOL_RESULT, data);
    }

    /**
     * 推送结构化地图指令（event: map_action），并记录到本轮动作快照中。
     * 若载荷超过外置阈值，则自动转存为临时产物并下发 LOAD_ARTIFACT。
     */
    public void emitMapAction(MapActionPayload actionPayload) {
        if (actionPayload == null) {
            return;
        }
        MapActionPayload toSend = maybeOffloadArtifact(actionPayload);
        recordedMapActions.add(toSend);
        send(SseEventType.MAP_ACTION, toSend);
    }

    /** 推送整轮对话彻底结束事件（event: done），携带落库消息 ID 与 Token 统计 */
    public void emitDone(String messageId, Map<String, Object> usage) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        if (messageId != null) {
            data.put("messageId", messageId);
        }
        if (usage != null && !usage.isEmpty()) {
            data.put("usage", usage);
        }
        send(SseEventType.DONE, data);
    }

    /** 推送结构化业务或系统错误事件（event: error） */
    public void emitError(String code, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code != null ? code : "INTERNAL_ERROR");
        data.put("message", message != null ? message : "未知错误");
        send(SseEventType.ERROR, data);
    }

    /** 返回本轮已下发地图动作列表的线程安全快照，供助手消息落库与历史回放 */
    public List<MapActionPayload> getRecordedMapActions() {
        synchronized (recordedMapActions) {
            return new ArrayList<>(recordedMapActions);
        }
    }

    /** 注册客户端异常断连回调（若注册时连接已意外关闭则立即触发） */
    public void setOnDisconnect(Runnable onDisconnect) {
        this.onDisconnect = onDisconnect;
        if (closed.get() && disconnectNotified.compareAndSet(false, true) && onDisconnect != null) {
            dispatchDisconnectCallback(onDisconnect);
        }
    }

    /** 判断当前 SSE 通道是否已关闭（正常完成或异常断连均返回 {@code true}） */
    public boolean isClosed() {
        return closed.get();
    }

    /** 幂等结束当前 SSE 流：停止心跳调度、标记关闭并完成底层 {@link SseEmitter} */
    public void complete() {
        // 正常结束流前先置位 disconnectNotified，避免 emitter.complete() 误触发异常断连回调
        disconnectNotified.set(true);
        if (closed.compareAndSet(false, true)) {
            cancelHeartbeat();
            synchronized (sendLock) {
                try {
                    emitter.complete();
                } catch (Exception ex) {
                    log.debug("Ignoring emitter complete error for session {}: {}", sessionId, ex.getMessage());
                }
            }
        }
    }

    /** 实现 {@link AutoCloseable}，委托 {@link #complete()} 安全释放连接 */
    @Override
    public void close() {
        complete();
    }

    /**
     * 检查地图载荷体积：超过阈值（默认 200KB）时将原始 payload 写入 Redis/内存产物缓存，
     * 仅通过 SSE 下发轻量的 {@code LOAD_ARTIFACT} 引用，避免大 GeoJSON 阻塞流式通道。
     */
    private MapActionPayload maybeOffloadArtifact(MapActionPayload original) {
        if (artifactCacheService == null) {
            return original;
        }
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(original);
            if (bytes.length <= artifactOffloadBytes) {
                return original;
            }
            String artifactId = artifactCacheService.storeArtifact(ownerUserId, original.payload());
            Map<String, Object> offloadPayload = new LinkedHashMap<>();
            offloadPayload.put("artifactId", artifactId);
            offloadPayload.put("targetAction", original.action());
            offloadPayload.put("url", "/api/v1/artifacts/" + artifactId);
            if (original.payload() != null && original.payload().containsKey("bbox")) {
                offloadPayload.put("bbox", original.payload().get("bbox"));
            }
            log.info("Offloaded large map_action ({} bytes) to artifact {}", bytes.length, artifactId);
            return MapActionPayload.of(MapActionType.LOAD_ARTIFACT, offloadPayload);
        } catch (Exception ex) {
            log.warn("Artifact offload check failed, sending inline: {}", ex.getMessage());
            return original;
        }
    }

    /** 在串行发送锁保护下将事件对象序列化为 JSON 并写入 {@link SseEmitter}，写失败时自动触发断连清理 */
    private void send(SseEventType eventType, Object data) {
        if (closed.get()) {
            return;
        }
        synchronized (sendLock) {
            if (closed.get()) {
                return;
            }
            try {
                String json = objectMapper.writeValueAsString(data);
                emitter.send(SseEmitter.event()
                        .name(eventType.getEventName())
                        .data(json, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                log.debug("SSE client disconnected for session {} on event {}: {}", sessionId, eventType.getEventName(), ex.getMessage());
                markDisconnected();
            }
        }
    }

    /** 定时发送 SSE 注释心跳帧（`: heartbeat`），兼容 Nginx 与浏览器长连接保活 */
    private void sendHeartbeat() {
        if (closed.get()) {
            cancelHeartbeat();
            return;
        }
        synchronized (sendLock) {
            if (closed.get()) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | IllegalStateException ex) {
                log.debug("Heartbeat failed (client gone) for session {}", sessionId);
                markDisconnected();
            }
        }
    }

    /** 标记客户端异常断连，停止心跳并仅触发一次 {@code onDisconnect} 业务取消回调 */
    private void markDisconnected() {
        closed.set(true);
        cancelHeartbeat();
        Runnable callback = this.onDisconnect;
        if (callback != null && disconnectNotified.compareAndSet(false, true)) {
            dispatchDisconnectCallback(callback);
        }
    }

    /** 通过 Spring 托管虚拟线程执行器异步派发断连回调，避免阻塞 Servlet 容器回调线程 */
    private void dispatchDisconnectCallback(Runnable callback) {
        if (disconnectExecutor != null) {
            disconnectExecutor.execute(callback);
        } else {
            callback.run();
        }
    }

    /** 标记 SSE 正常关闭并停止定时心跳 */
    private void markClosed() {
        closed.set(true);
        cancelHeartbeat();
    }

    /** 取消正在运行的定时心跳任务 */
    private void cancelHeartbeat() {
        ScheduledFuture<?> future = this.heartbeatFuture;
        if (future != null) {
            future.cancel(false);
        }
    }
}
