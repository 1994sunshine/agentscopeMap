// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { App as AntdApp } from 'antd';
import { Resizable } from 'react-resizable';
import SessionSidebar from '@/components/SessionSidebar/SessionSidebar';
import MapCanvas from '@/components/MapCanvas/MapCanvas';
import ChatPanel from '@/components/ChatPanel/ChatPanel';
import MemoryDrawer from '@/components/MemoryDrawer/MemoryDrawer';
import { compactSession, getSessionContext } from '@/apis/session';
import { listMemories } from '@/apis/memory';
import { listSkills } from '@/apis/skill';
import type { SessionContextStatus, SkillSummary } from '@/types/agent';
import { useAppDispatch, useAppSelector } from '@/store';
import { logoutUser } from '@/store/slices/authSlice';
import {
  createNewSession,
  fetchSessions,
  removeSession,
  setCurrentSessionId,
} from '@/store/slices/sessionSlice';
import {
  clearSessionMessages,
  fetchSessionMessages,
  initEmptySessionMessages,
} from '@/store/slices/chatSlice';
import { mergeOverlayStats, resetOverlayStats } from '@/store/slices/mapSlice';
import { useAgentStream } from '@/hooks/useAgentStream';
import { clearAiMapOverlays, replayMapActions } from '@/utils/mapActionExecutor';
import { mapRegistry } from '@/utils/mapRegistry';
import type { MapActionEventData } from '@/types/sse';

/**
 * AgentScopeMap 三栏主工作台：
 * 左侧可折叠历史会话栏（含“我的长期记忆”抽屉入口）+ 中央 MapLibre GL v5 画布
 * + 右侧可拖拽调宽的 AI 对话面板（含 15 轮上下文压缩条与内置技能快捷芯片）。
 */
const MapAgentWorkspace: React.FC = () => {
  const { message } = AntdApp.useApp();
  const dispatch = useAppDispatch();

  /** 左侧历史会话栏折叠状态 */
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);
  /** 右侧对话面板宽度（像素，支持拖拽条在 360~760px 间动态调整） */
  const [chatWidth, setChatWidth] = useState(440);
  /** 当前会话上下文状态与手动压缩中标志 */
  const [sessionContext, setSessionContext] = useState<SessionContextStatus | null>(null);
  const [compacting, setCompacting] = useState(false);
  /** 内置地图技能目录与当前显式选中的技能 */
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [selectedSkill, setSelectedSkill] = useState<string | null>(null);
  /** “我的长期记忆”管理抽屉开关与侧边栏计数徽标 */
  const [memoryDrawerOpen, setMemoryDrawerOpen] = useState(false);
  const [memoryCount, setMemoryCount] = useState(0);

  const user = useAppSelector((s) => s.auth.user);
  const sessions = useAppSelector((s) => s.session.sessions);
  const currentSessionId = useAppSelector((s) => s.session.currentSessionId);
  const loadingList = useAppSelector((s) => s.session.loadingList);
  const creating = useAppSelector((s) => s.session.creating);

  const messagesBySession = useAppSelector((s) => s.chat.messagesBySession);
  const activeSessionId = useAppSelector((s) => s.chat.activeSessionId);
  const loadingHistory = useAppSelector((s) => s.chat.loadingHistory);
  const mapReady = useAppSelector((s) => s.map.mapReady);

  /** 记录最近一次已完成历史地图重放的会话 ID，避免 mapReady 与历史消息异步到达时序竞争 */
  const lastReplayedSessionRef = useRef<string | null>(null);

  const { isStreaming, sendMessage, stopStreaming } = useAgentStream();

  const currentSession = useMemo(
    () => sessions.find((s) => s.sessionId === currentSessionId) || null,
    [sessions, currentSessionId]
  );

  const currentMessages = useMemo(
    () => (currentSessionId ? messagesBySession[currentSessionId] || [] : []),
    [currentSessionId, messagesBySession]
  );

  // 首次挂载时拉取历史会话列表、内置技能目录与长期记忆条数
  useEffect(() => {
    void dispatch(fetchSessions());
    void listSkills()
      .then((list) => setSkills(list))
      .catch(() => {
        // 技能目录拉取失败时静默降级为自动模式
      });
    void listMemories({})
      .then((list) => setMemoryCount(list.length))
      .catch(() => {
        // 忽略初始化计数拉取失败
      });
  }, [dispatch]);

  /** 刷新指定会话的上下文轮次进度与压缩指标 */
  const refreshSessionContext = useCallback(async (sessionId: string | null) => {
    if (!sessionId) {
      setSessionContext(null);
      return;
    }
    try {
      const ctx = await getSessionContext(sessionId);
      setSessionContext(ctx);
    } catch {
      // 忽略尚未持久化或已被删除的临时会话查询异常
    }
  }, []);

  // 切换当前会话时同步拉取上下文状态
  useEffect(() => {
    void refreshSessionContext(currentSessionId);
  }, [currentSessionId, refreshSessionContext]);

  // Effect 1：切换至尚未缓存历史消息的会话时拉取消息（正在新建并发流式对话的会话跳过拉取）
  useEffect(() => {
    if (!currentSessionId) return;
    if (isStreaming && activeSessionId === currentSessionId) return;
    if (messagesBySession[currentSessionId] !== undefined) return;

    void dispatch(fetchSessionMessages(currentSessionId))
      .unwrap()
      .catch(() => {
        // 历史消息加载异常由 chatSlice 统一记录
      });
  }, [activeSessionId, currentSessionId, dispatch, isStreaming, messagesBySession]);

  // Effect 2：待地图实例（mapReady）与当前会话历史消息均就绪后，自动重放最后一轮有效地图指令
  useEffect(() => {
    if (!mapReady || !currentSessionId) return;
    if (isStreaming && activeSessionId === currentSessionId) return;

    const sessionMessages = messagesBySession[currentSessionId];
    if (sessionMessages === undefined) return;
    if (lastReplayedSessionRef.current === currentSessionId) return;

    lastReplayedSessionRef.current = currentSessionId;
    const lastWithActions = [...sessionMessages]
      .reverse()
      .find((m) => m.role === 'assistant' && m.mapActions.length > 0);
    if (lastWithActions) {
      void replayMapActions(mapRegistry.getMap(), lastWithActions.mapActions, {
        clearFirst: true,
      }).then((stats) => {
        dispatch(resetOverlayStats());
        dispatch(mergeOverlayStats(stats));
      });
    } else {
      clearAiMapOverlays(mapRegistry.getMap());
      dispatch(resetOverlayStats());
    }
  }, [activeSessionId, currentSessionId, dispatch, isStreaming, mapReady, messagesBySession]);

  /** 创建新会话并初始化空消息缓存，清空上一会话遗留的地图叠加层 */
  const handleCreateSession = useCallback(async () => {
    try {
      const created = await dispatch(createNewSession('新地图对话')).unwrap();
      dispatch(initEmptySessionMessages(created.sessionId));
      lastReplayedSessionRef.current = created.sessionId;
      clearAiMapOverlays(mapRegistry.getMap());
      dispatch(resetOverlayStats());
      void refreshSessionContext(created.sessionId);
    } catch (err) {
      message.error(err instanceof Error ? err.message : '创建会话失败');
    }
  }, [dispatch, message, refreshSessionContext]);

  /** 切换历史会话（地图重放统一由 Effect 2 在 mapReady 与消息就绪后触发） */
  const handleSelectSession = useCallback(
    (sessionId: string) => {
      if (sessionId !== currentSessionId) {
        lastReplayedSessionRef.current = null;
      }
      dispatch(setCurrentSessionId(sessionId));
    },
    [currentSessionId, dispatch]
  );

  /** 删除会话并清理对应的本地缓存消息与地图图层 */
  const handleDeleteSession = useCallback(
    async (sessionId: string) => {
      try {
        await dispatch(removeSession(sessionId)).unwrap();
        dispatch(clearSessionMessages(sessionId));
        if (sessionId === currentSessionId) {
          lastReplayedSessionRef.current = null;
          clearAiMapOverlays(mapRegistry.getMap());
          dispatch(resetOverlayStats());
        }
        message.success('会话已删除');
      } catch (err) {
        message.error(err instanceof Error ? err.message : '删除会话失败');
      }
    },
    [currentSessionId, dispatch, message]
  );

  /** 点击任意历史助手消息的“在地图上重放”按钮时，清空当前覆盖物并还原该轮地图状态 */
  const handleReplayMapActions = useCallback(
    async (actions: MapActionEventData[]) => {
      if (!actions.length) return;
      const stats = await replayMapActions(mapRegistry.getMap(), actions, { clearFirst: true });
      dispatch(resetOverlayStats());
      dispatch(mergeOverlayStats(stats));
      message.success(`已在地图上重放 ${actions.length} 条地图指令`);
    },
    [dispatch, message]
  );

  /** 发送用户消息（支持由欢迎卡片临时覆盖技能名），本轮完成后自动刷新上下文指标 */
  const handleSendMessage = useCallback(
    (text: string, overrideSkill?: string | null) => {
      const skillToUse = overrideSkill !== undefined ? overrideSkill : selectedSkill;
      void sendMessage(text, {
        skillName: skillToUse,
        onTurnComplete: (sid) => {
          void refreshSessionContext(sid);
          void listMemories({})
            .then((list) => setMemoryCount(list.length))
            .catch(() => {
              // 忽略轮次结束后的记忆计数刷新异常
            });
        },
      }).catch((err) => {
        message.error(err instanceof Error ? err.message : '发送消息失败');
      });
    },
    [message, refreshSessionContext, selectedSkill, sendMessage]
  );

  /** 手动触发当前会话上下文压缩 */
  const handleCompactContext = useCallback(async () => {
    if (!currentSessionId || isStreaming || compacting) return;
    setCompacting(true);
    try {
      const updated = await compactSession(currentSessionId);
      setSessionContext(updated);
      message.success('上下文已压缩为精简摘要');
    } catch (err) {
      message.error(err instanceof Error ? err.message : '压缩上下文失败');
    } finally {
      setCompacting(false);
    }
  }, [compacting, currentSessionId, isStreaming, message]);

  /** 安全退出登录：先中止活跃 SSE 生成，再调用登出并清空地图叠加层与 Redux 状态 */
  const handleLogout = useCallback(async () => {
    if (isStreaming) {
      await stopStreaming();
    }
    await dispatch(logoutUser());
    message.success('已安全退出登录');
  }, [dispatch, isStreaming, message, stopStreaming]);

  return (
    <div className="asm-workspace">
      <SessionSidebar
        collapsed={sidebarCollapsed}
        user={user}
        sessions={sessions}
        currentSessionId={currentSessionId}
        memoryCount={memoryCount}
        loading={loadingList}
        creating={creating}
        disabledSwitch={isStreaming}
        onToggleCollapse={() => setSidebarCollapsed((c) => !c)}
        onCreateSession={handleCreateSession}
        onOpenMemories={() => setMemoryDrawerOpen(true)}
        onSelectSession={handleSelectSession}
        onDeleteSession={handleDeleteSession}
        onLogout={handleLogout}
      />

      <main className="asm-workspace__map-pane">
        <MapCanvas />
      </main>

      <Resizable
        width={chatWidth}
        height={0}
        axis="x"
        resizeHandles={['w']}
        minConstraints={[360, 0]}
        maxConstraints={[760, 0]}
        onResize={(_e, data) => setChatWidth(data.size.width)}
        handle={
          <div className="asm-splitter-handle" title="左右拖拽调整对话面板宽度">
            <span className="asm-splitter-handle__grip" />
          </div>
        }
      >
        <div className="asm-workspace__chat-pane" style={{ width: chatWidth }}>
          <ChatPanel
            session={currentSession}
            sessionContext={sessionContext}
            compacting={compacting}
            skills={skills}
            selectedSkill={selectedSkill}
            messages={currentMessages}
            loadingHistory={loadingHistory}
            isStreaming={isStreaming}
            onSelectSkill={setSelectedSkill}
            onCompactContext={handleCompactContext}
            onCreateSession={handleCreateSession}
            onSendMessage={handleSendMessage}
            onStopStreaming={stopStreaming}
            onReplayMapActions={handleReplayMapActions}
          />
        </div>
      </Resizable>

      <MemoryDrawer
        open={memoryDrawerOpen}
        onClose={() => setMemoryDrawerOpen(false)}
        onCountChange={setMemoryCount}
      />
    </div>
  );
};

export default MapAgentWorkspace;
