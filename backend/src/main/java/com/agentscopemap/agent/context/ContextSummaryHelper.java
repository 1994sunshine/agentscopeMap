// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.agent.context;

import com.agentscopemap.config.LlmProperties;
import com.agentscopemap.domain.entity.ChatMessage;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 上下文 Token 估算与结构化摘要生成工具类。
 * 优先调用当前配置的 LLM 将早期轮次压缩为高密度中文摘要（保留地点、坐标、路线结论与待续任务）；
 * 在 API Key 未配置、单元测试或模型超时场景下自动降级为确定性规则摘要，保证零阻塞。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContextSummaryHelper {

    private static final int SUMMARY_MAX_CHARS = 1800;
    private static final int SINGLE_ENTRY_FALLBACK_MAX_CHARS = 160;
    private static final int SUMMARY_TIMEOUT_SECONDS = 15;
    private static final String PLACEHOLDER_API_KEY = "your-llm-api-key-here";

    private static final String COMPACTION_SYSTEM_PROMPT = """
            你是地图智能体的上下文压缩器。请将历史对话压缩为精炼、结构化的中文摘要，供后续推理继续使用。
            要求：
            1. 严格保留已确认的地点名称、WGS84 经纬度坐标、城市名、路线距离/耗时结论以及用户的明确约束条件；
            2. 删除寒暄、重复描述和冗长中间细节；
            3. 分条输出（如：【已确认地点】【路线/检索结论】【未完成意图】），总字数控制在 500 字以内。
            """;

    private final LlmProperties llmProperties;

    /** 估算单段文本的 Token 数（中文约 1.5 字符/Token，ASCII 约 4 字符/Token） */
    public int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjkCount = 0;
        int asciiCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch > 127) {
                cjkCount++;
            } else {
                asciiCount++;
            }
        }
        return (int) Math.ceil(cjkCount / 1.5) + (int) Math.ceil(asciiCount / 4.0);
    }

    /** 估算 AgentScope 消息列表的近似 Token 总数 */
    public int estimateMsgListTokens(List<Msg> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (Msg msg : messages) {
            total += 8;
            String text = extractReadableText(msg);
            total += estimateTokens(text);
        }
        return total;
    }

    /** 估算数据库历史消息列表的近似 Token 总数 */
    public int estimateChatMessagesTokens(List<ChatMessage> messages, String existingSummary) {
        int total = estimateTokens(existingSummary);
        if (messages == null) {
            return total;
        }
        for (ChatMessage msg : messages) {
            total += 8;
            total += estimateTokens(msg.getContent());
            if (msg.getToolCalls() != null) {
                total += Math.min(200, estimateTokens(msg.getToolCalls()));
            }
        }
        return total;
    }

    /** 基于 AgentScope Msg 列表生成压缩摘要（支持增量合并已有摘要） */
    public String summarizeAgentMessages(Model model, String existingSummary, List<Msg> olderMessages) {
        String transcript = buildTranscriptFromAgentMessages(olderMessages);
        return summarizeTranscript(model, existingSummary, transcript);
    }

    /** 基于持久化 ChatMessage 列表生成压缩摘要（供手动 /compact 接口使用） */
    public String summarizeChatMessages(Model model, String existingSummary, List<ChatMessage> olderMessages) {
        StringBuilder sb = new StringBuilder();
        if (olderMessages != null) {
            for (ChatMessage msg : olderMessages) {
                if (msg.getContent() == null || msg.getContent().isBlank()) {
                    continue;
                }
                String roleLabel = "user".equalsIgnoreCase(msg.getRole()) ? "用户" : "助手";
                sb.append(roleLabel).append("：").append(truncate(msg.getContent().trim(), 400)).append("\n");
            }
        }
        return summarizeTranscript(model, existingSummary, sb.toString());
    }

    /** 提取 AgentScope Msg 中的可读文本（包含普通文本与工具结果文本） */
    public String extractReadableText(Msg msg) {
        if (msg == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String text = msg.getTextContent();
        if (text != null && !text.isBlank()) {
            sb.append(text);
        }
        List<ContentBlock> blocks = msg.getContent();
        if (blocks != null) {
            for (ContentBlock block : blocks) {
                if (block instanceof ToolResultBlock trb && trb.getOutput() != null) {
                    for (ContentBlock out : trb.getOutput()) {
                        if (out instanceof TextBlock tb && tb.getText() != null) {
                            if (!sb.isEmpty()) {
                                sb.append('\n');
                            }
                            sb.append(tb.getText());
                        }
                    }
                }
            }
        }
        return sb.toString();
    }

    /** 统一摘要调度入口：优先调用大模型生成高质量摘要，无有效 Key 或调用失败时自动降级为确定性规则摘要 */
    private String summarizeTranscript(Model model, String existingSummary, String transcript) {
        if ((transcript == null || transcript.isBlank()) && (existingSummary == null || existingSummary.isBlank())) {
            return "";
        }
        if (transcript == null || transcript.isBlank()) {
            return truncate(existingSummary.trim(), SUMMARY_MAX_CHARS);
        }

        if (model != null && hasUsableLlmKey()) {
            try {
                String llmSummary = callModelForSummary(model, existingSummary, transcript);
                if (llmSummary != null && !llmSummary.isBlank()) {
                    return truncate(llmSummary.trim(), SUMMARY_MAX_CHARS);
                }
            } catch (Exception ex) {
                log.warn("LLM context compaction failed, falling back to deterministic summary: {}", ex.getMessage());
            }
        }

        return buildDeterministicSummary(existingSummary, transcript);
    }

    /** 调用当前配置的流式大模型对历史对话文本做结构化增量压缩（15 秒超时保护） */
    private String callModelForSummary(Model model, String existingSummary, String transcript) {
        StringBuilder userPrompt = new StringBuilder();
        if (existingSummary != null && !existingSummary.isBlank()) {
            userPrompt.append("## 已有历史摘要\n").append(existingSummary.trim()).append("\n\n");
        }
        userPrompt.append("## 需要增量压缩的新增历史轮次\n").append(truncate(transcript, 6000));

        List<Msg> promptMsgs = List.of(
                Msg.builder().role(MsgRole.SYSTEM).name("system").textContent(COMPACTION_SYSTEM_PROMPT).build(),
                Msg.builder().role(MsgRole.USER).name("user").textContent(userPrompt.toString()).build()
        );
        GenerateOptions opts = GenerateOptions.builder()
                .temperature(0.2)
                .maxTokens(800)
                .stream(true)
                .build();

        StringBuilder result = new StringBuilder();
        List<ChatResponse> chunks = model.stream(promptMsgs, List.of(), opts)
                .collectList()
                .block(Duration.ofSeconds(SUMMARY_TIMEOUT_SECONDS));

        if (chunks != null) {
            for (ChatResponse chunk : chunks) {
                if (chunk == null || chunk.getContent() == null) {
                    continue;
                }
                for (ContentBlock block : chunk.getContent()) {
                    if (block instanceof TextBlock tb && tb.getText() != null) {
                        result.append(tb.getText());
                    }
                }
            }
        }
        return result.toString().trim();
    }

    /** 将 AgentScope 消息列表平铺为纯文本对话记录，供摘要器输入 */
    private String buildTranscriptFromAgentMessages(List<Msg> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Msg msg : messages) {
            if (msg == null || msg.getRole() == MsgRole.SYSTEM) {
                continue;
            }
            String text = extractReadableText(msg).trim();
            if (text.isEmpty()) {
                continue;
            }
            String roleLabel = msg.getRole() == MsgRole.USER ? "用户" : "助手";
            sb.append(roleLabel).append("：").append(truncate(text, 320)).append("\n");
        }
        return sb.toString();
    }

    /** 降级规则摘要：保留已有摘要并逐行截断拼接关键历史记录，保证无模型/超时场景不阻塞主流程 */
    private String buildDeterministicSummary(String existingSummary, String transcript) {
        List<String> lines = new ArrayList<>();
        if (existingSummary != null && !existingSummary.isBlank()) {
            lines.add(truncate(existingSummary.trim(), 700));
        }
        String[] rawLines = transcript.split("\\R");
        for (String line : rawLines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                lines.add("- " + truncate(trimmed, SINGLE_ENTRY_FALLBACK_MAX_CHARS));
            }
        }
        return truncate(String.join("\n", lines), SUMMARY_MAX_CHARS);
    }

    /** 检查当前配置的大模型 API Key 是否为有效真实密钥（排除占位符与单元测试模拟 Key） */
    private boolean hasUsableLlmKey() {
        String key = llmProperties.getApiKey();
        return key != null
                && !key.isBlank()
                && !PLACEHOLDER_API_KEY.equals(key)
                && !"test-key".equals(key);
    }

    /** 按最大长度安全截断文本并在超出时追加省略号 */
    private String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
