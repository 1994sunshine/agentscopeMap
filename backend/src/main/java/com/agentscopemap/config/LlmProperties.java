// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 大模型与 AgentScope 运行参数配置（前缀 {@code llm.*}）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {
    /** 模型提供方：openai（默认，兼容 DashScope/Kimi/DeepSeek 等）或 dashscope */
    private String provider = "openai";
    /** OpenAI 兼容接口或 DashScope 基础 URL */
    private String baseUrl = "https://coding.dashscope.aliyuncs.com/v1";
    /** 模型 API Key（通过环境变量 LLM_API_KEY 注入） */
    private String apiKey = "";
    /** 目标模型名称（如 kimi-k2.5、qwen-max） */
    private String model = "kimi-k2.5";
    /** 采样温度，地图工具调用场景建议偏低以提高指令稳定性 */
    private double temperature = 0.3;
    /** 单次模型响应最大输出 Token 数 */
    private int maxTokens = 4096;
    /** ReAct 单轮最大推理/工具调用迭代上限，防止死循环消耗 Token */
    private int maxIters = 10;
    /** 是否启用深度思考输出（适用于支持 reasoning/thinking 的模型） */
    private boolean enableThinking = false;
    /** AgentScope 状态持久化模式：jdbc（默认 PostgreSQL）或 memory */
    private String stateStore = "jdbc";
    /** 单次模型调用超时时间（秒） */
    private int modelTimeoutSeconds = 90;
    /** 单次模型调用最大尝试次数（含首次调用，>=2 开启指数退避重试） */
    private int modelMaxAttempts = 2;
    /** 单次工具执行超时时间（秒） */
    private int toolTimeoutSeconds = 20;
    /** 单次工具执行最大尝试次数 */
    private int toolMaxAttempts = 1;
    /** 单例 ReActAgent 内存状态缓存最大活跃槽位数上限 */
    private int stateCacheMaxEntries = 500;
    /** 单例 ReActAgent 内存状态缓存空闲驱逐时间（分钟） */
    private int stateCacheIdleMinutes = 30;
}
