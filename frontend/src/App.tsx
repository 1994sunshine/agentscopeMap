// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useEffect } from 'react';
import { Provider } from 'react-redux';
import { App as AntdApp, ConfigProvider, Spin } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import dayjs from 'dayjs';
import 'dayjs/locale/zh-cn';
import { store, useAppDispatch, useAppSelector } from '@/store';
import { bootstrapAuth, clearAuth } from '@/store/slices/authSlice';
import { resetSessions } from '@/store/slices/sessionSlice';
import { resetChatState } from '@/store/slices/chatSlice';
import { resetOverlayStats } from '@/store/slices/mapSlice';
import { registerUnauthorizedHandler } from '@/utils/authStorage';
import { clearAiMapOverlays } from '@/utils/mapActionExecutor';
import { mapRegistry } from '@/utils/mapRegistry';
import { ThemeProvider, useThemeMode } from '@/theme/ThemeContext';
import { getAntdThemeConfig } from '@/theme-antd';
import AuthPage from '@/views/auth/AuthPage';
import MapAgentWorkspace from '@/views/workspace/MapAgentWorkspace';
import './App.scss';

dayjs.locale('zh-cn');

/**
 * 根级认证路由守卫：
 * - 启动时注册全局 401 失效清理器并执行 bootstrapAuth 校验本地 JWT
 * - 校验中展示居中加载动画，未登录渲染 AuthPage，已登录进入地图工作台
 */
const AppGate: React.FC = () => {
  const dispatch = useAppDispatch();
  const token = useAppSelector((s) => s.auth.token);
  const user = useAppSelector((s) => s.auth.user);
  const initialized = useAppSelector((s) => s.auth.initialized);

  useEffect(() => {
    registerUnauthorizedHandler(() => {
      clearAiMapOverlays(mapRegistry.getMap());
      dispatch(resetSessions());
      dispatch(resetChatState());
      dispatch(resetOverlayStats());
      dispatch(clearAuth());
    });

    void dispatch(bootstrapAuth());

    return () => {
      registerUnauthorizedHandler(null);
    };
  }, [dispatch]);

  if (!initialized) {
    return (
      <div className="asm-app-boot">
        <Spin size="large" tip="正在校验登录状态..." />
      </div>
    );
  }

  if (!token || !user) {
    return <AuthPage />;
  }

  return <MapAgentWorkspace />;
};

/** 绑定双主题模式的 Ant Design 容器包装层 */
const ThemedAppShell: React.FC = () => {
  const { themeMode } = useThemeMode();
  return (
    <ConfigProvider locale={zhCN} theme={getAntdThemeConfig(themeMode)}>
      <AntdApp>
        <AppGate />
      </AntdApp>
    </ConfigProvider>
  );
};

const App: React.FC = () => {
  return (
    <Provider store={store}>
      <ThemeProvider>
        <ThemedAppShell />
      </ThemeProvider>
    </Provider>
  );
};

export default App;
