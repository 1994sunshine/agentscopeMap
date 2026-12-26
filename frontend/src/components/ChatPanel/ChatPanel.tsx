// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useEffect, useRef } from 'react';
import { Progress, Spin, Tooltip, Typography } from 'antd';
import {
  CarOutlined,
  CloudOutlined,
  CompassOutlined,
  CompressOutlined,
  EnvironmentOutlined,
  LoadingOutlined,
  StarOutlined,
} from '@ant-design/icons';
import type { SessionContextStatus, SkillSummary } from '@/types/agent';
import type { ChatMessage, ChatSession } from '@/types/chat';
import type { MapActionEventData } from '@/types/sse';
import { useAppSelector } from '@/store';
import MessageItem from './MessageItem';
import ChatInput from './ChatInput';

const { Text } = Typography;

interface QuickPromptItem {
  title: string;
  desc: string;
  prompt: string;
  skillName?: string;
  icon: React.ReactNode;
}

/** 上海东方明珠塔场景快捷示例提示词（采用单色线性图标，保持极简视觉克制） */
const SHANGHAI_QUICK_PROMPTS: QuickPromptItem[] = [
  {
    title: '周边选址调研',
    desc: '东方明珠塔 1.5km 地铁与咖啡馆配套',
    prompt: '帮我调研上海东方明珠塔周边 1.5 公里内的地铁站、咖啡馆和商超配套，并在地图标注',
    skillName: 'around-scout',
    icon: <EnvironmentOutlined />,
  },
  {
    title: '多模式出行对比',
    desc: '东方明珠塔 → 上海虹桥站驾车/地铁/骑行对比',
    prompt: '对比从上海东方明珠塔到上海虹桥站开车、坐地铁和骑行分别需要多久，并在地图画出最优路线',
    skillName: 'commute-comparator',
    icon: <CarOutlined />,
  },
  {
    title: '一日游行程规划',
    desc: '陆家嘴与外滩景点串联、天气查询与路线绘制',
    prompt: '帮我规划一个上海东方明珠塔、陆家嘴与外滩周边一日游行程，查一下今天和明天天气并给出防绕路游览顺序',
    skillName: 'trip-planner',
    icon: <CloudOutlined />,
  },
  {
    title: '记住常用地点',
    desc: '存入跨会话长期记忆，后续直接说“回家/去公司”',
    prompt: '请记住：我家在上海徐汇区徐家汇，公司在浦东新区陆家嘴东方明珠附近，平时短途出行优先骑行',
    icon: <StarOutlined />,
  },
];

/** 将 Token 数量格式化为紧凑字符串（如 2400 -> 2.4k） */
function formatCompactTokens(tokens?: number): string {
  if (!tokens || tokens <= 0) return '';
  if (tokens >= 1000) {
    return `${(tokens / 1000).toFixed(1)}k`;
  }
  return `${tokens}`;
}

interface ChatPanelProps {
  session: ChatSession | null;
  sessionContext: SessionContextStatus | null;
  compacting: boolean;
  skills: SkillSummary[];
  selectedSkill: string | null;
  messages: ChatMessage[];
  loadingHistory: boolean;
  isStreaming: boolean;
  onSelectSkill: (skillName: string | null) => void;
  onCompactContext: () => void;
  onCreateSession: () => void;
  onSendMessage: (text: string, overrideSkill?: string | null) => void;
  onStopStreaming: () => void;
  onReplayMapActions: (actions: MapActionEventData[]) => void;
}

/**
 * 右侧 AI 对话主面板（Antigravity × Codex 风格）：
 * 极简 48px 顶栏（集成会话标题、呼吸状态点与上下文压缩入口）、
 * 留白欢迎页、Codex 风格执行轨迹消息流以及一体化底部悬浮输入卡片。
 */
const ChatPanel: React.FC<ChatPanelProps> = ({
  session,
  sessionContext,
  compacting,
  skills,
  selectedSkill,
  messages,
  loadingHistory,
  isStreaming,
  onSelectSkill,
  onCompactContext,
  onCreateSession,
  onSendMessage,
  onStopStreaming,
  onReplayMapActions,
}) => {
  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const overlayStats = useAppSelector((s) => s.map.overlayStats);
  const totalOverlays =
    overlayStats.poiCount +
    overlayStats.routeCount +
    overlayStats.polygonCount +
    overlayStats.artifactCount;

  // 新消息到达或流式分片增长时自动滚动到底部（若用户已向上翻阅较远则不强行打断）
  const lastMsg = messages[messages.length - 1];
  const scrollTrigger = `${messages.length}-${lastMsg?.content.length ?? 0}-${lastMsg?.thinking?.length ?? 0}-${lastMsg?.toolCalls.length ?? 0}`;

  useEffect(() => {
    const el = scrollContainerRef.current;
    if (!el) return;
    const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    if (distanceToBottom < 220 || isStreaming) {
      el.scrollTop = el.scrollHeight;
    }
  }, [scrollTrigger, isStreaming]);

  const turnCount = sessionContext?.turnCount ?? 0;
  const maxTurns = sessionContext?.maxTurns ?? 15;
  const usagePercent = Math.round((sessionContext?.usageRatio ?? 0) * 100);
  const estimatedTokenLabel = formatCompactTokens(sessionContext?.estimatedTokens);
  const compactedCount = sessionContext?.compactedCount ?? 0;
  const turnLimitReached = Boolean(sessionContext?.turnLimitReached);
  const isTurnWarning = !turnLimitReached && turnCount >= Math.max(1, maxTurns - 3);
  const canCompact = Boolean(session && !isStreaming && messages.length >= 2);

  const contextTooltipContent = (
    <div className="asm-context-tooltip">
      <div className="asm-context-tooltip__row">
        <span>会话轮次</span>
        <strong>
          {turnCount} / {maxTurns} 轮
        </strong>
      </div>
      <div className="asm-context-tooltip__row">
        <span>估算 Token</span>
        <strong>
          {sessionContext?.estimatedTokens ?? 0} / {sessionContext?.tokenBudget ?? 16000} ({usagePercent}%)
        </strong>
      </div>
      <Progress
        percent={Math.min(100, usagePercent)}
        size="small"
        showInfo={false}
        strokeColor={usagePercent >= 80 ? '#EF4444' : usagePercent >= 60 ? '#F59E0B' : '#10B981'}
        style={{ margin: '6px 0' }}
      />
      {compactedCount > 0 && (
        <div className="asm-context-tooltip__summary">
          <div className="asm-context-tooltip__summary-title">已压缩 {compactedCount} 次 · 最新摘要</div>
          <div>{sessionContext?.contextSummary || '已生成结构化摘要'}</div>
        </div>
      )}
    </div>
  );

  return (
    <section className="asm-chat-panel">
      <header className="asm-chat-panel__header">
        <div className="asm-chat-panel__title-group">
          <Text strong ellipsis className="asm-chat-panel__title">
            {session?.title || '地图智能体'}
          </Text>
          <span
            className={`asm-status-dot ${isStreaming ? 'is-streaming' : 'is-ready'}`}
            title={isStreaming ? '流式推演中' : '就绪'}
          />
          {isStreaming && <span className="asm-status-label">推演中</span>}
        </div>

        <div className="asm-chat-panel__header-right">
          <Tooltip title={contextTooltipContent} placement="bottomRight">
            <span
              className={`asm-context-pill ${
                turnLimitReached ? 'is-danger' : isTurnWarning ? 'is-warning' : ''
              }`}
            >
              <span className="asm-context-pill__ring" />
              <span>
                {turnCount}/{maxTurns} 轮
                {estimatedTokenLabel ? ` · ${estimatedTokenLabel}` : ''}
                {compactedCount > 0 ? ` · 缩×${compactedCount}` : ''}
              </span>
            </span>
          </Tooltip>

          {session && (
            <Tooltip title="手动将早期轮次压缩为结构化摘要，释放上下文窗口">
              <button
                type="button"
                className="asm-compact-btn"
                disabled={!canCompact || compacting}
                onClick={onCompactContext}
              >
                {compacting ? <LoadingOutlined /> : <CompressOutlined />}
                <span>压缩</span>
              </button>
            </Tooltip>
          )}
        </div>
      </header>

      <div ref={scrollContainerRef} className="asm-chat-panel__messages">
        {loadingHistory ? (
          <div className="asm-chat-panel__center">
            <Spin tip="正在加载历史对话..." />
          </div>
        ) : messages.length === 0 ? (
          <div className="asm-welcome">
            <div className="asm-welcome__hero">
              <div className="asm-welcome__emblem">
                <CompassOutlined />
              </div>
              <h2 className="asm-welcome__title">AgentScopeMap</h2>
              <p className="asm-welcome__subtitle">
                空间检索、多模式路径规划与跨会话地图记忆
              </p>
            </div>

            <div className="asm-welcome__grid">
              {SHANGHAI_QUICK_PROMPTS.map((item) => (
                <button
                  key={item.title}
                  type="button"
                  className="asm-prompt-card"
                  disabled={isStreaming || turnLimitReached}
                  onClick={() => onSendMessage(item.prompt, item.skillName)}
                >
                  <span className="asm-prompt-card__icon">{item.icon}</span>
                  <div className="asm-prompt-card__title">{item.title}</div>
                  <div className="asm-prompt-card__desc">{item.desc}</div>
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="asm-message-list">
            {messages.map((msg) => (
              <MessageItem
                key={msg.id}
                message={msg}
                onReplayMapActions={onReplayMapActions}
              />
            ))}
          </div>
        )}
      </div>

      <ChatInput
        isStreaming={isStreaming}
        turnLimitReached={turnLimitReached}
        maxTurns={maxTurns}
        skills={skills}
        selectedSkill={selectedSkill}
        overlayCount={totalOverlays}
        onSelectSkill={onSelectSkill}
        onCreateSession={onCreateSession}
        onSend={(text) => onSendMessage(text)}
        onStop={onStopStreaming}
      />
    </section>
  );
};

export default ChatPanel;
