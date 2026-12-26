// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useState } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { Alert, Tooltip } from 'antd';
import {
  BulbOutlined,
  CheckOutlined,
  CopyOutlined,
  DownOutlined,
  EnvironmentOutlined,
  RightOutlined,
} from '@ant-design/icons';
import type { ChatMessage } from '@/types/chat';
import type { MapActionEventData } from '@/types/sse';
import ToolCallCard from './ToolCallCard';

interface MessageItemProps {
  message: ChatMessage;
  onReplayMapActions: (actions: MapActionEventData[]) => void;
}

/**
 * 单条对话消息渲染组件（Codex × Antigravity 极简编辑流风格）：
 * - 用户消息：克制柔灰圆角气泡右对齐，去冗余头像
 * - 助手消息：无外框全宽排版 + 可折叠竖向时间轴执行轨迹（思考过程 + 工具步骤）+ 清晰 Markdown 正文 + 轻量操作栏
 */
const MessageItem: React.FC<MessageItemProps> = ({ message, onReplayMapActions }) => {
  const [thinkingExpanded, setThinkingExpanded] = useState(false);
  const [copied, setCopied] = useState(false);

  const isUser = message.role === 'user';
  const hasThinking = Boolean(message.thinking && message.thinking.trim());
  /** 正在思考且尚未吐出正文时自动展开思考面板，正文开始后可手动折叠 */
  const isActivelyThinking = Boolean(message.isStreaming && hasThinking && !message.content);
  const showThinkingBody = thinkingExpanded || isActivelyThinking;
  const hasTrace = hasThinking || message.toolCalls.length > 0;

  /** 一键复制助手 Markdown 回复正文 */
  const handleCopyContent = async () => {
    if (!message.content) return;
    try {
      await navigator.clipboard.writeText(message.content);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      // 忽略无剪贴板权限时的复制异常
    }
  };

  if (isUser) {
    return (
      <div className="asm-msg asm-msg--user">
        <div className="asm-msg__bubble asm-msg__bubble--user">
          <div className="asm-msg__user-text">{message.content}</div>
        </div>
      </div>
    );
  }

  return (
    <div className="asm-msg asm-msg--assistant">
      <div className="asm-msg__assistant-body">
        {/* Codex / Antigravity 标志性可折叠执行轨迹（思考过程 + 工具调用步骤时间轴） */}
        {hasTrace && (
          <div className="asm-trace">
            {hasThinking && (
              <div className="asm-thinking">
                <button
                  type="button"
                  className="asm-thinking__toggle"
                  onClick={() => setThinkingExpanded((prev) => !prev)}
                >
                  <BulbOutlined className="asm-thinking__icon" />
                  <span className="asm-thinking__label">
                    {isActivelyThinking ? '正在深度思考...' : '思考过程'}
                  </span>
                  <span className="asm-thinking__chevron">
                    {showThinkingBody ? <DownOutlined /> : <RightOutlined />}
                  </span>
                </button>
                {showThinkingBody && <div className="asm-thinking__body">{message.thinking}</div>}
              </div>
            )}

            {message.toolCalls.length > 0 && (
              <div className="asm-trace__timeline">
                {message.toolCalls.map((tool) => (
                  <ToolCallCard key={tool.toolCallId} tool={tool} />
                ))}
              </div>
            )}
          </div>
        )}

        {/* 安全 Markdown 正文渲染（禁止原始 HTML，外链统一附带 noopener noreferrer） */}
        {message.content ? (
          <div className="asm-markdown">
            <ReactMarkdown
              remarkPlugins={[remarkGfm]}
              components={{
                a: ({ href, children }) => (
                  <a href={href} target="_blank" rel="noopener noreferrer">
                    {children}
                  </a>
                ),
              }}
            >
              {message.content}
            </ReactMarkdown>
            {message.isStreaming && <span className="asm-cursor" />}
          </div>
        ) : message.isStreaming && !hasTrace ? (
          <div className="asm-msg__placeholder">
            <span className="asm-typing-dots">
              <i />
              <i />
              <i />
            </span>
            <span className="asm-msg__placeholder-text">正在分析地图上下文并规划工具调用...</span>
          </div>
        ) : null}

        {/* 不可恢复错误提示条 */}
        {message.error && (
          <Alert
            type="error"
            showIcon
            message={message.error}
            style={{ marginTop: 10, padding: '6px 10px' }}
          />
        )}

        {/* 底部极简操作条：复制回复 + 地图重放 + Token 遥测 */}
        {!message.isStreaming && (message.content || message.mapActions.length > 0 || message.tokenUsage) && (
          <div className="asm-msg__footer">
            <div className="asm-msg__footer-actions">
              {message.content && (
                <Tooltip title={copied ? '已复制' : '复制回复'}>
                  <button
                    type="button"
                    className="asm-msg__action-btn"
                    onClick={handleCopyContent}
                  >
                    {copied ? <CheckOutlined /> : <CopyOutlined />}
                    <span>{copied ? '已复制' : '复制'}</span>
                  </button>
                </Tooltip>
              )}

              {message.mapActions.length > 0 && (
                <Tooltip title="在地图上重新渲染本轮对话产生的图层与视图">
                  <button
                    type="button"
                    className="asm-msg__action-btn"
                    onClick={() => onReplayMapActions(message.mapActions)}
                  >
                    <EnvironmentOutlined />
                    <span>重放图层 ({message.mapActions.length})</span>
                  </button>
                </Tooltip>
              )}
            </div>

            {message.tokenUsage && (
              <span className="asm-msg__tokens">
                {message.tokenUsage.promptTokens ?? 0} in · {message.tokenUsage.completionTokens ?? 0} out
              </span>
            )}
          </div>
        )}
      </div>
    </div>
  );
};

export default MessageItem;
