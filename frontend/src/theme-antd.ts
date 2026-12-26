// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import type { ThemeConfig } from 'antd';
import { theme } from 'antd';
import type { ThemeMode } from '@/theme/ThemeContext';

const FONT_FAMILY =
  "'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif";

/**
 * 按当前主题模式生成 Ant Design 5 全局配置：
 * - light：Antigravity 极简浅色风格（柔和瓷白画布 + 墨黑主操作）
 * - dark：Codex 深色石墨风格（深空分层表面 + 纯白高对比主操作）
 */
export function getAntdThemeConfig(mode: ThemeMode): ThemeConfig {
  const isDark = mode === 'dark';

  return {
    algorithm: isDark ? theme.darkAlgorithm : theme.defaultAlgorithm,
    token: isDark
      ? {
          colorPrimary: '#F2F4F8',
          colorInfo: '#38BDF8',
          colorSuccess: '#10B981',
          colorWarning: '#F59E0B',
          colorError: '#F87171',
          colorBgLayout: '#0E1014',
          colorBgContainer: '#15181F',
          colorBgElevated: '#1A1E26',
          colorBorder: 'rgba(255, 255, 255, 0.10)',
          colorBorderSecondary: 'rgba(255, 255, 255, 0.06)',
          colorText: '#F2F4F8',
          colorTextSecondary: '#9BA3B0',
          colorTextTertiary: '#6E7685',
          borderRadius: 10,
          borderRadiusLG: 14,
          fontFamily: FONT_FAMILY,
          fontSize: 13.5,
        }
      : {
          colorPrimary: '#111318',
          colorInfo: '#111318',
          colorSuccess: '#10B981',
          colorWarning: '#F59E0B',
          colorError: '#EF4444',
          colorBgLayout: '#F6F7F9',
          colorBgContainer: '#FFFFFF',
          colorBgElevated: '#FFFFFF',
          colorBorder: 'rgba(15, 23, 42, 0.10)',
          colorBorderSecondary: 'rgba(15, 23, 42, 0.06)',
          colorText: '#111318',
          colorTextSecondary: '#5B6472',
          colorTextTertiary: '#8A93A2',
          borderRadius: 10,
          borderRadiusLG: 14,
          fontFamily: FONT_FAMILY,
          fontSize: 13.5,
        },
    components: {
      Button: {
        borderRadius: 10,
        controlHeight: 36,
        primaryColor: isDark ? '#111318' : '#FFFFFF',
        primaryShadow: 'none',
        defaultShadow: 'none',
      },
      Input: {
        borderRadius: 10,
        activeShadow: isDark
          ? '0 0 0 2px rgba(242, 244, 248, 0.14)'
          : '0 0 0 2px rgba(17, 19, 24, 0.08)',
      },
      Drawer: {
        colorBgElevated: isDark ? '#14171D' : '#FFFFFF',
      },
      Popover: {
        colorBgElevated: isDark ? '#181C24' : '#FFFFFF',
      },
      Tooltip: {
        colorBgSpotlight: isDark ? '#252A36' : '#181B22',
      },
      Tag: {
        borderRadiusSM: 6,
      },
      Segmented: {
        trackBg: isDark ? '#1C2029' : '#F1F3F6',
        itemSelectedBg: isDark ? '#2A303D' : '#FFFFFF',
      },
    },
  };
}

export default getAntdThemeConfig;
