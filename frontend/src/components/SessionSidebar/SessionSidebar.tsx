// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useMemo } from 'react';
import { Avatar, Button, Popconfirm, Spin, Tooltip, Typography } from 'antd';
import {
  BookOutlined,
  CompassOutlined,
  DeleteOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  MoonOutlined,
  PlusOutlined,
  SunOutlined,
} from '@ant-design/icons';
import dayjs from 'dayjs';
import type { ChatSession } from '@/types/chat';
import type { UserProfile } from '@/types/auth';
import { useThemeMode } from '@/theme/ThemeContext';

const { Text } = Typography;

interface SessionSidebarProps {
  collapsed: boolean;
  user: UserProfile | null;
  sessions: ChatSession[];
  currentSessionId: string | null;
  memoryCount: number;
  loading: boolean;
  creating: boolean;
  disabledSwitch?: boolean;
  onToggleCollapse: () => void;
  onCreateSession: () => void;
  onOpenMemories: () => void;
  onSelectSession: (sessionId: string) => void;
  onDeleteSession: (sessionId: string) => void;
  onLogout: () => void;
}

interface SessionGroup {
  label: string;
  items: ChatSession[];
}

/** 提取用户展示首字母，用于左侧底部圆形头像 */
function getUserInitial(user: UserProfile | null): string {
  const label = (user?.nickname || user?.username || 'U').trim();
  return label.charAt(0).toUpperCase();
}

/** 按更新时间将会话归组为“今天 / 过去 7 天 / 更早” */
function groupSessionsByRecency(sessions: ChatSession[]): SessionGroup[] {
  const now = dayjs();
  const todayStart = now.startOf('day');
  const weekStart = now.subtract(7, 'day').startOf('day');

  const today: ChatSession[] = [];
  const lastWeek: ChatSession[] = [];
  const earlier: ChatSession[] = [];

  for (const s of sessions) {
    const updated = s.updatedAt ? dayjs(s.updatedAt) : now;
    if (updated.isAfter(todayStart) || updated.isSame(todayStart)) {
      today.push(s);
    } else if (updated.isAfter(weekStart) || updated.isSame(weekStart)) {
      lastWeek.push(s);
    } else {
      earlier.push(s);
    }
  }

  const groups: SessionGroup[] = [];
  if (today.length > 0) groups.push({ label: '今天', items: today });
  if (lastWeek.length > 0) groups.push({ label: '过去 7 天', items: lastWeek });
  if (earlier.length > 0) groups.push({ label: '更早', items: earlier });
  return groups;
}

/**
 * 左侧可折叠极简工作台侧边栏（Antigravity × Codex 风格）：
 * 集成新建对话、长期记忆入口（带实时条数徽标）、时间分组会话列表以及底部账号/双主题切换/退出操作。
 */
const SessionSidebar: React.FC<SessionSidebarProps> = ({
  collapsed,
  user,
  sessions,
  currentSessionId,
  memoryCount,
  loading,
  creating,
  disabledSwitch,
  onToggleCollapse,
  onCreateSession,
  onOpenMemories,
  onSelectSession,
  onDeleteSession,
  onLogout,
}) => {
  const { isDark, toggleThemeMode } = useThemeMode();
  const displayName = user?.nickname || user?.username || '已登录用户';
  const initial = getUserInitial(user);

  const groupedSessions = useMemo(() => groupSessionsByRecency(sessions), [sessions]);

  if (collapsed) {
    return (
      <aside className="asm-sidebar is-collapsed">
        <div className="asm-sidebar__collapsed-top">
          <Tooltip title="展开侧边栏" placement="right">
            <Button
              type="text"
              icon={<MenuUnfoldOutlined />}
              onClick={onToggleCollapse}
              className="asm-sidebar__icon-btn"
            />
          </Tooltip>
          <Tooltip title="新建对话" placement="right">
            <Button
              type="primary"
              icon={<PlusOutlined />}
              loading={creating}
              disabled={disabledSwitch}
              onClick={onCreateSession}
              className="asm-sidebar__icon-btn asm-sidebar__new-icon-btn"
            />
          </Tooltip>
          <Tooltip title={`我的记忆 (${memoryCount})`} placement="right">
            <Button
              type="text"
              icon={<BookOutlined />}
              onClick={onOpenMemories}
              className="asm-sidebar__icon-btn"
            />
          </Tooltip>
        </div>

        <div className="asm-sidebar__collapsed-bottom">
          <Tooltip title={isDark ? '切换浅色主题' : '切换深色主题'} placement="right">
            <Button
              type="text"
              icon={isDark ? <SunOutlined /> : <MoonOutlined />}
              onClick={toggleThemeMode}
              className="asm-sidebar__icon-btn"
            />
          </Tooltip>
          <Tooltip
            title={`${displayName}${user?.username ? ` (@${user.username})` : ''}`}
            placement="right"
          >
            <Avatar size={30} className="asm-sidebar__avatar">
              {initial}
            </Avatar>
          </Tooltip>
          <Popconfirm
            title="确定退出当前账号吗？"
            okText="退出登录"
            cancelText="取消"
            placement="rightBottom"
            onConfirm={onLogout}
          >
            <Tooltip title="退出登录" placement="right">
              <Button
                type="text"
                icon={<LogoutOutlined />}
                className="asm-sidebar__icon-btn asm-sidebar__logout-btn"
              />
            </Tooltip>
          </Popconfirm>
        </div>
      </aside>
    );
  }

  return (
    <aside className="asm-sidebar">
      <div className="asm-sidebar__header">
        <div className="asm-sidebar__brand">
          <span className="asm-sidebar__logo">
            <CompassOutlined />
          </span>
          <span className="asm-sidebar__title">AgentScopeMap</span>
        </div>
        <Tooltip title="收起侧边栏">
          <Button
            type="text"
            size="small"
            icon={<MenuFoldOutlined />}
            onClick={onToggleCollapse}
            className="asm-sidebar__collapse-btn"
          />
        </Tooltip>
      </div>

      <div className="asm-sidebar__actions">
        <button
          type="button"
          className="asm-sidebar__new-btn"
          disabled={creating || disabledSwitch}
          onClick={onCreateSession}
        >
          <PlusOutlined />
          <span>{creating ? '创建中...' : '新建对话'}</span>
        </button>

        <button
          type="button"
          className="asm-sidebar__nav-row"
          onClick={onOpenMemories}
        >
          <span className="asm-sidebar__nav-left">
            <BookOutlined className="asm-sidebar__nav-icon" />
            <span>我的记忆</span>
          </span>
          <span className="asm-sidebar__count-pill">{memoryCount}</span>
        </button>
      </div>

      <div className="asm-sidebar__list">
        {loading && sessions.length === 0 ? (
          <div className="asm-sidebar__center">
            <Spin size="small" />
          </div>
        ) : sessions.length === 0 ? (
          <div className="asm-sidebar__empty">
            <span>暂无历史会话</span>
            <small>在右侧输入问题即可开始</small>
          </div>
        ) : (
          groupedSessions.map((group) => (
            <div key={group.label} className="asm-sidebar__group">
              <div className="asm-sidebar__section-label">{group.label}</div>
              {group.items.map((session) => {
                const active = session.sessionId === currentSessionId;
                const isRunning = session.status === 'RUNNING';
                return (
                  <div
                    key={session.sessionId}
                    className={`asm-session-item ${active ? 'is-active' : ''}`}
                    onClick={() => {
                      if (!disabledSwitch && !active) {
                        onSelectSession(session.sessionId);
                      }
                    }}
                  >
                    <div className="asm-session-item__main">
                      <span
                        className={`asm-session-item__dot ${isRunning ? 'is-running' : active ? 'is-active' : ''}`}
                      />
                      <Text ellipsis={{ tooltip: session.title }} className="asm-session-item__title">
                        {session.title}
                      </Text>
                    </div>

                    <Popconfirm
                      title="确定删除该会话吗？"
                      description="删除后历史消息与地图记录将不可恢复"
                      okText="删除"
                      cancelText="取消"
                      okButtonProps={{ danger: true }}
                      onConfirm={(e) => {
                        e?.stopPropagation();
                        onDeleteSession(session.sessionId);
                      }}
                      onCancel={(e) => e?.stopPropagation()}
                    >
                      <Button
                        type="text"
                        size="small"
                        className="asm-session-item__del"
                        icon={<DeleteOutlined />}
                        onClick={(e) => e.stopPropagation()}
                      />
                    </Popconfirm>
                  </div>
                );
              })}
            </div>
          ))
        )}
      </div>

      {/* 底部当前用户档案、浅/深双主题切换与退出登录操作栏 */}
      <div className="asm-sidebar__user">
        <div className="asm-sidebar__user-info">
          <Avatar size={30} className="asm-sidebar__avatar">
            {initial}
          </Avatar>
          <div className="asm-sidebar__user-meta">
            <Text strong ellipsis className="asm-sidebar__user-name">
              {displayName}
            </Text>
            {user?.username && (
              <Text ellipsis className="asm-sidebar__user-handle">
                @{user.username}
              </Text>
            )}
          </div>
        </div>

        <div className="asm-sidebar__user-actions">
          <Tooltip title={isDark ? '切换浅色主题（Antigravity）' : '切换深色主题（Codex）'}>
            <Button
              type="text"
              size="small"
              icon={isDark ? <SunOutlined /> : <MoonOutlined />}
              onClick={toggleThemeMode}
              className="asm-sidebar__footer-btn"
            />
          </Tooltip>

          <Popconfirm
            title="确定退出当前账号吗？"
            description="退出后将清理当前工作台缓存并回到登录页"
            okText="退出登录"
            cancelText="取消"
            placement="topRight"
            onConfirm={onLogout}
          >
            <Tooltip title="退出登录">
              <Button
                type="text"
                size="small"
                icon={<LogoutOutlined />}
                className="asm-sidebar__footer-btn asm-sidebar__logout-btn"
              />
            </Tooltip>
          </Popconfirm>
        </div>
      </div>
    </aside>
  );
};

export default SessionSidebar;
