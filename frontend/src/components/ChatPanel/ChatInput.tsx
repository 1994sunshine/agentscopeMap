// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useState } from 'react';
import { Alert, Button, Input, Tooltip } from 'antd';
import {
  ArrowUpOutlined,
  LinkOutlined,
  PlusOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import type { SkillSummary } from '@/types/agent';

interface ChatInputProps {
  isStreaming: boolean;
  disabled?: boolean;
  turnLimitReached?: boolean;
  maxTurns?: number;
  skills: SkillSummary[];
  selectedSkill: string | null;
  overlayCount?: number;
  placeholder?: string;
  onSelectSkill: (skillName: string | null) => void;
  onCreateSession: () => void;
  onSend: (text: string) => void;
  onStop: () => void;
}

/**
 * 底部一体化悬浮输入卡片（Antigravity × Codex 风格）：
 * - 上方为无边框自适应多行输入区
 * - 底部内嵌技能快捷选择胶囊、地图视口/图层同步状态，以及右侧高对比圆形发送/停止按钮
 * - 达到单会话 15 轮硬上限时阻止继续发送并引导新建会话（自动继承长期记忆）
 */
const ChatInput: React.FC<ChatInputProps> = ({
  isStreaming,
  disabled,
  turnLimitReached,
  maxTurns = 15,
  skills,
  selectedSkill,
  overlayCount = 0,
  placeholder,
  onSelectSkill,
  onCreateSession,
  onSend,
  onStop,
}) => {
  const [value, setValue] = useState('');
  const inputDisabled = Boolean(disabled || turnLimitReached);
  const canSend = Boolean(value.trim()) && !isStreaming && !inputDisabled;

  /** 校验非空与可用状态后清空输入框并派发消息 */
  const handleSend = () => {
    const trimmed = value.trim();
    if (!trimmed || isStreaming || inputDisabled) return;
    setValue('');
    onSend(trimmed);
  };

  /** 监听回车发送，忽略中文 IME 拼音选词阶段的 Enter 按键 */
  const handleKeyDown: React.KeyboardEventHandler<HTMLTextAreaElement> = (e) => {
    if (e.nativeEvent.isComposing) return;
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      handleSend();
    }
  };

  return (
    <div className="asm-chat-input">
      {turnLimitReached && (
        <Alert
          type="warning"
          showIcon
          banner
          style={{ marginBottom: 10, borderRadius: 10 }}
          message={`当前会话已达 ${maxTurns} 轮上限，请新建会话继续（长期记忆会自动保留）`}
          action={
            <Button size="small" type="primary" icon={<PlusOutlined />} onClick={onCreateSession}>
              新建会话
            </Button>
          }
        />
      )}

      <div className="asm-composer">
        <Input.TextArea
          value={value}
          onChange={(e) => setValue(e.target.value)}
          onKeyDown={handleKeyDown}
          disabled={inputDisabled}
          placeholder={
            turnLimitReached
              ? '当前会话已达轮次上限，请点击上方“新建会话”继续...'
              : placeholder || '输入地点查询、周边检索、路径规划，或让助手记住常用地址...'
          }
          autoSize={{ minRows: 2, maxRows: 5 }}
          variant="borderless"
          className="asm-composer__textarea"
        />

        <div className="asm-composer__footer">
          <div className="asm-composer__tools">
            {skills.length > 0 && (
              <div className="asm-skill-bar">
                <button
                  type="button"
                  className={`asm-skill-chip ${selectedSkill === null ? 'is-active' : ''}`}
                  disabled={isStreaming}
                  onClick={() => onSelectSkill(null)}
                >
                  <ThunderboltOutlined />
                  <span>自动技能</span>
                </button>
                {skills.map((skill) => {
                  const active = selectedSkill === skill.name;
                  return (
                    <Tooltip key={skill.name} title={skill.description} placement="top">
                      <button
                        type="button"
                        className={`asm-skill-chip ${active ? 'is-active' : ''}`}
                        disabled={isStreaming}
                        onClick={() => onSelectSkill(active ? null : skill.name)}
                      >
                        {skill.displayName}
                      </button>
                    </Tooltip>
                  );
                })}
              </div>
            )}

            <div className="asm-composer__context-hint">
              <LinkOutlined />
              <span>
                {overlayCount > 0 ? `已同步视口 · ${overlayCount} 个图层` : '已联动当前地图视口'}
              </span>
            </div>
          </div>

          <div className="asm-composer__submit-wrap">
            {isStreaming ? (
              <Tooltip title="停止生成">
                <button
                  type="button"
                  className="asm-composer__stop-btn"
                  onClick={onStop}
                  aria-label="停止生成"
                >
                  <span className="asm-composer__stop-square" />
                </button>
              </Tooltip>
            ) : (
              <Tooltip title="发送（Enter）">
                <button
                  type="button"
                  className="asm-composer__send-btn"
                  disabled={!canSend}
                  onClick={handleSend}
                  aria-label="发送消息"
                >
                  <ArrowUpOutlined />
                </button>
              </Tooltip>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};

export default ChatInput;
