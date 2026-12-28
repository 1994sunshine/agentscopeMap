// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 上下文管理配置项（单会话轮次硬上限、滑动窗口与自动/手动压缩阈值）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.context")
public class ContextProperties {

    /** 单会话最大对话轮次硬上限（默认 15 轮，达到后引导新开会话） */
    private int maxTurns = 15;

    /** 滑动窗口与压缩时保留的最近完整轮次数（默认保留最近 4 轮） */
    private int keepRecentTurns = 4;

    /** 未压缩历史轮次达到该阈值时触发自动摘要压缩（默认 8 轮） */
    private int autoCompactTurnThreshold = 8;

    /** 估算 Token 达到该阈值时触发自动摘要压缩（默认 16000） */
    private int autoCompactTokenThreshold = 16000;

    /** 早期轮次工具返回结果在滑窗裁剪时允许保留的最大字符数 */
    private int maxToolResultCharsInHistory = 600;
}
