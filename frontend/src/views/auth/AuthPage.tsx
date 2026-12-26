// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useState } from 'react';
import { Alert, App as AntdApp, Button, Form, Input, Segmented, Tooltip, Typography } from 'antd';
import {
  CompassOutlined,
  IdcardOutlined,
  LockOutlined,
  MailOutlined,
  MoonOutlined,
  SunOutlined,
  UserOutlined,
} from '@ant-design/icons';
import { useAppDispatch, useAppSelector } from '@/store';
import { clearAuthError, loginUser, registerUser } from '@/store/slices/authSlice';
import { useThemeMode } from '@/theme/ThemeContext';

const { Text } = Typography;

type AuthTabKey = 'login' | 'register';

interface LoginFormValues {
  username: string;
  password: string;
}

interface RegisterFormValues {
  username: string;
  nickname?: string;
  email?: string;
  password: string;
  confirmPassword: string;
}

/** 用户名合法性校验正则：3~32 位字母、数字、下划线、点或连字符 */
const USERNAME_PATTERN = /^[a-zA-Z0-9_.-]{3,32}$/;

/**
 * 独立认证页面（登录 / 注册）：
 * 采用与主工作台一致的 Antigravity × Codex 极简双主题视觉规范，支持右上角一键切换浅/深主题。
 */
const AuthPage: React.FC = () => {
  const { message } = AntdApp.useApp();
  const dispatch = useAppDispatch();
  const { isDark, toggleThemeMode } = useThemeMode();

  const authLoading = useAppSelector((s) => s.auth.authLoading);
  const authError = useAppSelector((s) => s.auth.error);

  const [activeTab, setActiveTab] = useState<AuthTabKey>('login');
  const [loginForm] = Form.useForm<LoginFormValues>();
  const [registerForm] = Form.useForm<RegisterFormValues>();

  /** 切换登录/注册 Tab 时清空上一次错误提示 */
  const handleTabChange = (key: AuthTabKey) => {
    setActiveTab(key);
    dispatch(clearAuthError());
  };

  /** 提交账号密码登录 */
  const handleLoginFinish = async (values: LoginFormValues) => {
    try {
      const res = await dispatch(
        loginUser({
          username: values.username.trim(),
          password: values.password,
        })
      ).unwrap();
      message.success(`欢迎回来，${res.user.nickname || res.user.username}`);
    } catch {
      // 失败提示由 authSlice.error 统一渲染在顶部 Alert 中
    }
  };

  /** 提交新用户注册并自动登录 */
  const handleRegisterFinish = async (values: RegisterFormValues) => {
    try {
      const res = await dispatch(
        registerUser({
          username: values.username.trim(),
          password: values.password,
          nickname: values.nickname?.trim() || undefined,
          email: values.email?.trim() || undefined,
        })
      ).unwrap();
      message.success(
        `注册成功，欢迎使用 AgentScopeMap，${res.user.nickname || res.user.username}`
      );
    } catch {
      // 失败提示由 authSlice.error 统一渲染在顶部 Alert 中
    }
  };

  return (
    <div className="asm-auth-page">
      <div className="asm-auth-page__theme-toggle">
        <Tooltip title={isDark ? '切换浅色主题' : '切换深色主题'}>
          <Button
            type="text"
            icon={isDark ? <SunOutlined /> : <MoonOutlined />}
            onClick={toggleThemeMode}
          />
        </Tooltip>
      </div>

      <div className="asm-auth-card">
        <div className="asm-auth-card__brand">
          <div className="asm-auth-card__logo">
            <CompassOutlined />
          </div>
          <h1 className="asm-auth-card__title">AgentScopeMap</h1>
          <p className="asm-auth-card__subtitle">
            空间智能体工作台 · AgentScope 2.1 × MapLibre GL v5
          </p>
        </div>

        <Segmented
          block
          value={activeTab}
          onChange={(val) => handleTabChange(val as AuthTabKey)}
          options={[
            { label: '账号登录', value: 'login' },
            { label: '注册新账号', value: 'register' },
          ]}
          style={{ marginBottom: 18 }}
        />

        {authError && (
          <Alert
            type="error"
            showIcon
            closable
            message={authError}
            onClose={() => dispatch(clearAuthError())}
            style={{ marginBottom: 16 }}
          />
        )}

        {activeTab === 'login' ? (
          <Form<LoginFormValues>
            form={loginForm}
            layout="vertical"
            size="large"
            requiredMark={false}
            onFinish={handleLoginFinish}
            onValuesChange={() => authError && dispatch(clearAuthError())}
          >
            <Form.Item
              name="username"
              label="用户名"
              rules={[{ required: true, message: '请输入用户名' }]}
            >
              <Input
                prefix={<UserOutlined className="asm-input-icon" />}
                placeholder="请输入用户名（如 admin / demo）"
                autoComplete="username"
                autoFocus
              />
            </Form.Item>

            <Form.Item
              name="password"
              label="密码"
              rules={[{ required: true, message: '请输入密码' }]}
            >
              <Input.Password
                prefix={<LockOutlined className="asm-input-icon" />}
                placeholder="请输入密码"
                autoComplete="current-password"
              />
            </Form.Item>

            <Form.Item style={{ marginBottom: 6, marginTop: 22 }}>
              <Button type="primary" htmlType="submit" block loading={authLoading}>
                登录进入工作台
              </Button>
            </Form.Item>
          </Form>
        ) : (
          <Form<RegisterFormValues>
            form={registerForm}
            layout="vertical"
            size="middle"
            requiredMark={false}
            onFinish={handleRegisterFinish}
            onValuesChange={() => authError && dispatch(clearAuthError())}
          >
            <Form.Item
              name="username"
              label="用户名"
              rules={[
                { required: true, message: '请输入用户名' },
                {
                  pattern: USERNAME_PATTERN,
                  message: '用户名需为 3~32 位字母、数字、下划线、点或连字符',
                },
              ]}
            >
              <Input
                prefix={<UserOutlined className="asm-input-icon" />}
                placeholder="3~32 位字母、数字或 _ . -"
                autoComplete="username"
              />
            </Form.Item>

            <Form.Item
              name="nickname"
              label="昵称（可选）"
              rules={[{ max: 32, message: '昵称长度不能超过 32 个字符' }]}
            >
              <Input
                prefix={<IdcardOutlined className="asm-input-icon" />}
                placeholder="展示名称，默认同用户名"
              />
            </Form.Item>

            <Form.Item
              name="email"
              label="邮箱（可选）"
              rules={[{ type: 'email', message: '请输入正确的邮箱地址' }]}
            >
              <Input
                prefix={<MailOutlined className="asm-input-icon" />}
                placeholder="example@domain.com"
                autoComplete="email"
              />
            </Form.Item>

            <Form.Item
              name="password"
              label="密码"
              rules={[
                { required: true, message: '请设置登录密码' },
                { min: 6, message: '密码长度至少为 6 位' },
              ]}
            >
              <Input.Password
                prefix={<LockOutlined className="asm-input-icon" />}
                placeholder="至少 6 位字符"
                autoComplete="new-password"
              />
            </Form.Item>

            <Form.Item
              name="confirmPassword"
              label="确认密码"
              dependencies={['password']}
              rules={[
                { required: true, message: '请再次输入密码' },
                ({ getFieldValue }) => ({
                  validator(_, value) {
                    if (!value || getFieldValue('password') === value) {
                      return Promise.resolve();
                    }
                    return Promise.reject(new Error('两次输入的密码不一致'));
                  },
                }),
              ]}
            >
              <Input.Password
                prefix={<LockOutlined className="asm-input-icon" />}
                placeholder="再次输入登录密码"
                autoComplete="new-password"
              />
            </Form.Item>

            <Form.Item style={{ marginBottom: 6, marginTop: 18 }}>
              <Button type="primary" htmlType="submit" block loading={authLoading}>
                注册并登录
              </Button>
            </Form.Item>
          </Form>
        )}

        <div className="asm-auth-card__footer">
          <Text type="secondary" style={{ fontSize: 12 }}>
            各账号历史会话、地图图层与长期记忆均独立隔离存储
          </Text>
        </div>
      </div>
    </div>
  );
};

export default AuthPage;
