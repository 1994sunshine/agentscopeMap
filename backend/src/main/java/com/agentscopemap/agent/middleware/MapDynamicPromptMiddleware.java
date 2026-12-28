// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent.middleware;

import com.agentscopemap.agent.MapAgentPromptProvider;
import com.agentscopemap.agent.context.MapTurnContext;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.middleware.MiddlewareBase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.EnumSet;
import java.util.Set;

/**
 * 基于 AgentScope 2.1 原生 {@link MiddlewareBase#onSystemPrompt} 的动态系统提示词中间件。
 * <ul>
 *     <li>通过 {@code order() = 100} 确保在内置 {@code DynamicSkillMiddleware}（默认 0）之后执行，
 *         使静态角色规范与技能说明保持在最前段不变，最大化大模型 Prefix Cache 命中率；</li>
 *     <li>每轮推理从 {@link RuntimeContext} 提取 {@link MapTurnContext}，无状态追加实时地图快照、
 *         长期记忆、历史摘要与指定技能说明，使 {@code ReActAgent} 与 {@code Toolkit} 可安全复用为单例。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class MapDynamicPromptMiddleware implements MiddlewareBase {

    private static final int ORDER_AFTER_DYNAMIC_SKILLS = 100;

    private final MapAgentPromptProvider promptProvider;

    /** 仅挂载 ON_SYSTEM_PROMPT 扩展点，避免介入其他生命周期阶段产生多余调度开销 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_SYSTEM_PROMPT);
    }

    /** 排在 DynamicSkillMiddleware（默认 0）之后执行，确保动态上下文始终追加在 System Prompt 最末尾 */
    @Override
    public int order() {
        return ORDER_AFTER_DYNAMIC_SKILLS;
    }

    /** 在单轮 ReAct 推理构造系统提示词时，从 RuntimeContext 动态追加地图视口、长期记忆与摘要上下文 */
    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext runtimeContext, String sysPrompt) {
        MapTurnContext turnContext = runtimeContext != null ? runtimeContext.get(MapTurnContext.class) : null;
        if (turnContext == null) {
            return Mono.justOrEmpty(sysPrompt);
        }
        return Mono.just(promptProvider.appendDynamicContext(sysPrompt, turnContext));
    }
}
