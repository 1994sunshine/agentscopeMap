// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useState } from 'react';
import {
  CheckCircleFilled,
  CloseCircleFilled,
  DownOutlined,
  LoadingOutlined,
  RightOutlined,
} from '@ant-design/icons';
import type { ToolCallRecord } from '@/types/chat';

interface ToolCallCardProps {
  tool: ToolCallRecord;
}

/**
 * Codex / Antigravity 风格时间轴工具执行步骤行：
 * 单行紧凑呈现状态点、工具标识胶囊、精简摘要与耗时，点击可展开查看 JSON 入参。
 */
const ToolCallCard: React.FC<ToolCallCardProps> = ({ tool }) => {
  /** 是否展开查看工具调用原始入参 JSON */
  const [expanded, setExpanded] = useState(false);

  const hasArgs = tool.args && Object.keys(tool.args).length > 0;
  const durationLabel =
    typeof tool.durationMs === 'number'
      ? tool.durationMs >= 1000
        ? `${(tool.durationMs / 1000).toFixed(1)}s`
        : `${tool.durationMs}ms`
      : null;

  const statusNode =
    tool.status === 'running' ? (
      <LoadingOutlined className="asm-trace-step__status is-running" />
    ) : tool.status === 'error' ? (
      <CloseCircleFilled className="asm-trace-step__status is-error" />
    ) : (
      <CheckCircleFilled className="asm-trace-step__status is-success" />
    );

  return (
    <div className={`asm-trace-step is-${tool.status}`}>
      <div
        className={`asm-trace-step__row ${hasArgs ? 'is-clickable' : ''}`}
        onClick={() => hasArgs && setExpanded((prev) => !prev)}
      >
        <span className="asm-trace-step__node">{statusNode}</span>

        <div className="asm-trace-step__content">
          <span className="asm-trace-step__code">{tool.toolName}</span>
          <span className="asm-trace-step__summary">
            {tool.summary || tool.displayName || '执行完成'}
          </span>
        </div>

        <div className="asm-trace-step__meta">
          {durationLabel && <span className="asm-trace-step__duration">{durationLabel}</span>}
          {hasArgs && (
            <span className="asm-trace-step__chevron">
              {expanded ? <DownOutlined /> : <RightOutlined />}
            </span>
          )}
        </div>
      </div>

      {expanded && hasArgs && (
        <div className="asm-trace-step__args">
          <pre>{JSON.stringify(tool.args, null, 2)}</pre>
        </div>
      )}
    </div>
  );
};

export default ToolCallCard;
