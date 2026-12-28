// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent.context;

import com.agentscopemap.config.ContextProperties;
import com.agentscopemap.domain.entity.ChatSession;
import com.agentscopemap.metrics.AgentMapMetrics;
import com.agentscopemap.service.SessionService;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.middleware.ModelRequestPreparer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于 AgentScope 2.1 原生 {@link ModelRequestPreparer} 的上下文滑窗裁剪与自动摘要压缩器。
 * <ul>
 *     <li>第一层（零成本滑窗）：始终保留最近 {@code keepRecentTurns} 轮完整对话与工具返回，折叠更早轮次中超长的工具原始文本；</li>
 *     <li>第二层（节流自动摘要压缩）：当未压缩轮次达到阈值或估算 Token 达上限时，按步长周期触发摘要压缩并持久化回
 *     {@code chat_session.context_summary}，避免超过阈值后每一轮都重复调用大模型做摘要，并防止与 System Prompt 中已有摘要重复注入。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MapContextCompactionPreparer implements ModelRequestPreparer {

    private static final String SUMMARY_SECTION_HEADER = "## 本会话早期历史摘要";

    private final ContextProperties contextProperties;
    private final ContextSummaryHelper summaryHelper;
    private final SessionService sessionService;
    private final AgentMapMetrics metrics;

    /** 在每次 ReAct 模型调用前异步触发上下文滑窗裁剪与阈值自动压缩 */
    @Override
    public Mono<ModelCallInput> prepare(
            Agent agent,
            RuntimeContext runtimeContext,
            ModelCallInput input,
            String phase,
            Purpose purpose
    ) {
        if (input == null || input.messages() == null || input.messages().isEmpty()) {
            return Mono.justOrEmpty(input);
        }

        return Mono.fromSupplier(() -> compactIfNeeded(runtimeContext, input));
    }

    /**
     * 对发往大模型的消息列表执行两阶段保护（滑窗裁剪 + 节流自动压缩）。
     * 该方法保持 public 以便单元测试直接验证裁剪与自动压缩逻辑。
     */
    public ModelCallInput compactIfNeeded(RuntimeContext runtimeContext, ModelCallInput input) {
        List<Msg> allMessages = input.messages();
        List<Msg> systemMessages = new ArrayList<>();
        List<Msg> conversationMessages = new ArrayList<>();

        for (Msg msg : allMessages) {
            if (msg != null && msg.getRole() == MsgRole.SYSTEM) {
                systemMessages.add(msg);
            } else if (msg != null) {
                conversationMessages.add(msg);
            }
        }

        List<Integer> turnStartIndices = findUserTurnStartIndices(conversationMessages);
        int keepTurns = Math.max(1, contextProperties.getKeepRecentTurns());
        if (turnStartIndices.size() <= keepTurns) {
            return input;
        }

        int splitTurnIdx = turnStartIndices.size() - keepTurns;
        int splitMessageIdx = turnStartIndices.get(splitTurnIdx);
        List<Msg> olderMessages = conversationMessages.subList(0, splitMessageIdx);
        List<Msg> recentMessages = conversationMessages.subList(splitMessageIdx, conversationMessages.size());

        // 第一层：折叠早期轮次中冗长的 ToolResultBlock 文本（零额外 LLM 成本）
        List<Msg> trimmedOlder = trimOlderToolResults(olderMessages);
        List<Msg> candidate = new ArrayList<>(systemMessages.size() + trimmedOlder.size() + recentMessages.size());
        candidate.addAll(systemMessages);
        candidate.addAll(trimmedOlder);
        candidate.addAll(recentMessages);

        int estimatedTokens = summaryHelper.estimateMsgListTokens(candidate);
        int turnThreshold = Math.max(keepTurns + 1, contextProperties.getAutoCompactTurnThreshold());
        boolean exceedTurns = turnStartIndices.size() >= turnThreshold;
        boolean exceedTokens = estimatedTokens >= contextProperties.getAutoCompactTokenThreshold();

        if (!exceedTurns && !exceedTokens) {
            return new ModelCallInput(candidate, input.tools(), input.options(), input.model());
        }

        // 第二层：节流自动摘要压缩
        // 若已有历史摘要且未到下一次步长周期（且未超 Token 上限），直接复用已有摘要并裁剪早期轮次，避免第 9~15 轮每轮都白调一次 LLM
        String sessionId = runtimeContext != null ? runtimeContext.getSessionId() : null;
        ChatSession session = sessionId != null ? sessionService.findSessionById(sessionId) : null;
        String existingSummary = session != null ? session.getContextSummary() : null;
        int compactedCount = (session != null && session.getCompactedCount() != null) ? session.getCompactedCount() : 0;

        boolean hasExistingSummary = existingSummary != null && !existingSummary.isBlank();
        int nextScheduledTurn = turnThreshold + compactedCount * keepTurns;
        boolean needFreshSummary = !hasExistingSummary || exceedTokens || turnStartIndices.size() >= nextScheduledTurn;

        String effectiveSummary = existingSummary;
        if (needFreshSummary) {
            String newSummary = summaryHelper.summarizeAgentMessages(input.model(), existingSummary, trimmedOlder);
            if (newSummary != null && !newSummary.isBlank()) {
                effectiveSummary = newSummary;
                if (sessionId != null) {
                    sessionService.recordAutoCompaction(sessionId, newSummary);
                    metrics.recordContextCompaction("auto");
                    log.info("Auto-compacted session {} context (turns={}, estTokens={}, compactedCount={})",
                            sessionId, turnStartIndices.size(), estimatedTokens, compactedCount + 1);
                }
            }
        }

        // 若 System Prompt 已由 MapDynamicPromptMiddleware 注入了摘要且本次复用旧摘要，则不再重复追加 context_summary 消息
        boolean systemHasSummary = systemMessages.stream().anyMatch(this::containsSummaryHeader);
        boolean shouldAppendSummaryMsg = effectiveSummary != null && !effectiveSummary.isBlank()
                && (!systemHasSummary || needFreshSummary);

        List<Msg> compacted = new ArrayList<>(systemMessages.size() + recentMessages.size() + 1);
        compacted.addAll(systemMessages);
        if (shouldAppendSummaryMsg) {
            compacted.add(Msg.builder()
                    .role(MsgRole.USER)
                    .name("context_summary")
                    .textContent("【早期历史对话压缩摘要（供延续上下文参考）】\n" + effectiveSummary)
                    .build());
        }
        compacted.addAll(recentMessages);

        return new ModelCallInput(compacted, input.tools(), input.options(), input.model());
    }

    /** 判断系统消息中是否已包含动态提示词注入的早期摘要小节，用于避免重复注入 */
    private boolean containsSummaryHeader(Msg systemMsg) {
        String text = systemMsg != null ? systemMsg.getTextContent() : null;
        return text != null && text.contains(SUMMARY_SECTION_HEADER);
    }

    /**
     * 找出所有真实用户提问（排除仅包含 ToolResultBlock 的工具回传消息）的起始索引，
     * 保证裁剪或压缩时永远不会拆断 ToolUse / ToolResult 配对。
     */
    private List<Integer> findUserTurnStartIndices(List<Msg> conversationMessages) {
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < conversationMessages.size(); i++) {
            Msg msg = conversationMessages.get(i);
            if (isHumanUserTurn(msg)) {
                indices.add(i);
            }
        }
        return indices;
    }

    /** 判定消息是否为真实人类用户输入（排除系统插入的 context_summary 摘要与纯工具回传消息） */
    private boolean isHumanUserTurn(Msg msg) {
        if (msg == null || msg.getRole() != MsgRole.USER) {
            return false;
        }
        if ("context_summary".equals(msg.getName())) {
            return false;
        }
        List<ToolResultBlock> toolResults = msg.getContentBlocks(ToolResultBlock.class);
        boolean hasOnlyToolResults = toolResults != null && !toolResults.isEmpty()
                && (msg.getTextContent() == null || msg.getTextContent().isBlank());
        return !hasOnlyToolResults;
    }

    /** 遍历早期轮次消息，仅裁剪超长的 ToolResultBlock 文本以保留工具调用结构完整性 */
    private List<Msg> trimOlderToolResults(List<Msg> olderMessages) {
        int maxChars = Math.max(120, contextProperties.getMaxToolResultCharsInHistory());
        List<Msg> result = new ArrayList<>(olderMessages.size());
        for (Msg msg : olderMessages) {
            List<ContentBlock> blocks = msg.getContent();
            if (blocks == null || blocks.isEmpty()) {
                result.add(msg);
                continue;
            }
            boolean modified = false;
            List<ContentBlock> newBlocks = new ArrayList<>(blocks.size());
            for (ContentBlock block : blocks) {
                if (block instanceof ToolResultBlock trb) {
                    ToolResultBlock trimmed = trimToolResultBlock(trb, maxChars);
                    if (trimmed != trb) {
                        modified = true;
                    }
                    newBlocks.add(trimmed);
                } else {
                    newBlocks.add(block);
                }
            }
            if (modified) {
                result.add(Msg.builder()
                        .role(msg.getRole())
                        .name(msg.getName())
                        .content(newBlocks)
                        .build());
            } else {
                result.add(msg);
            }
        }
        return result;
    }

    /** 对单个工具结果块中超出字数阈值的文本做截断并追加折叠标记 */
    private ToolResultBlock trimToolResultBlock(ToolResultBlock block, int maxChars) {
        List<ContentBlock> outputs = block.getOutput();
        if (outputs == null || outputs.isEmpty()) {
            return block;
        }
        boolean modified = false;
        List<ContentBlock> trimmedOutputs = new ArrayList<>(outputs.size());
        for (ContentBlock out : outputs) {
            if (out instanceof TextBlock tb && tb.getText() != null && tb.getText().length() > maxChars) {
                String shortened = tb.getText().substring(0, maxChars) + "...(早期工具输出已折叠)";
                trimmedOutputs.add(TextBlock.builder().text(shortened).build());
                modified = true;
            } else {
                trimmedOutputs.add(out);
            }
        }
        if (!modified) {
            return block;
        }
        return ToolResultBlock.of(block.getId(), block.getName(), trimmedOutputs);
    }
}
