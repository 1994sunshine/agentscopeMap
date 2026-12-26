// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

import React, { useCallback, useEffect, useState } from 'react';
import {
  App as AntdApp,
  Button,
  Drawer,
  Empty,
  Form,
  Input,
  InputNumber,
  Popconfirm,
  Segmented,
  Select,
  Space,
  Spin,
  Typography,
} from 'antd';
import {
  BookOutlined,
  BulbOutlined,
  DeleteOutlined,
  EditOutlined,
  EnvironmentOutlined,
  PlusOutlined,
  SettingOutlined,
} from '@ant-design/icons';
import {
  clearMemories,
  createMemory,
  deleteMemory,
  listMemories,
  updateMemory,
} from '@/apis/memory';
import type { MemoryCategory, MemoryUpsertRequest, UserMemory } from '@/types/agent';

const { Text, Paragraph } = Typography;

interface MemoryDrawerProps {
  open: boolean;
  onClose: () => void;
  onCountChange?: (count: number) => void;
}

/** 长期记忆三类标签名称与线性图标映射 */
const CATEGORY_META: Record<MemoryCategory, { label: string; icon: React.ReactNode }> = {
  LOCATION: { label: '常用地点', icon: <EnvironmentOutlined /> },
  PREFERENCE: { label: '出行偏好', icon: <SettingOutlined /> },
  FACT: { label: '收藏事实', icon: <BulbOutlined /> },
};

/**
 * “我的长期记忆”侧边抽屉（极简双主题风格）：
 * 支持按分类浏览、手动新增/编辑、单条删除与一键清空，并同步通知侧边栏更新总数角标。
 */
const MemoryDrawer: React.FC<MemoryDrawerProps> = ({ open, onClose, onCountChange }) => {
  const { message } = AntdApp.useApp();
  const [form] = Form.useForm<MemoryUpsertRequest>();

  /** 当前分类筛选值（ALL 表示全部） */
  const [categoryFilter, setCategoryFilter] = useState<'ALL' | MemoryCategory>('ALL');
  /** 当前展示的记忆列表 */
  const [memories, setMemories] = useState<UserMemory[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  /** 内联新增/编辑表单面板开关与当前编辑对象 */
  const [editorOpen, setEditorOpen] = useState(false);
  const [editingItem, setEditingItem] = useState<UserMemory | null>(null);

  /** 按当前分类筛选条件拉取登录用户的长期记忆列表 */
  const fetchList = useCallback(async () => {
    setLoading(true);
    try {
      const list = await listMemories({
        category: categoryFilter === 'ALL' ? '' : categoryFilter,
      });
      setMemories(list);
      if (categoryFilter === 'ALL') {
        onCountChange?.(list.length);
      }
    } catch (err) {
      message.error(err instanceof Error ? err.message : '加载长期记忆失败');
    } finally {
      setLoading(false);
    }
  }, [categoryFilter, message, onCountChange]);

  useEffect(() => {
    if (open) {
      void fetchList();
    }
  }, [open, fetchList]);

  /** 打开新建表单并按当前筛选分类预设默认值 */
  const openCreateForm = () => {
    setEditingItem(null);
    form.setFieldsValue({
      category: categoryFilter === 'ALL' ? 'LOCATION' : categoryFilter,
      title: '',
      content: '',
      tags: '',
      importance: 4,
    });
    setEditorOpen(true);
  };

  /** 打开编辑表单并回填当前记忆字段 */
  const openEditForm = (item: UserMemory) => {
    setEditingItem(item);
    form.setFieldsValue({
      category: item.category,
      title: item.title,
      content: item.content,
      tags: item.tags || '',
      importance: item.importance || 3,
    });
    setEditorOpen(true);
  };

  /** 提交新增或更新请求并在成功后刷新列表与总数 */
  const handleSubmit = async (values: MemoryUpsertRequest) => {
    setSaving(true);
    try {
      if (editingItem) {
        await updateMemory(editingItem.id, values);
        message.success('记忆已更新');
      } else {
        await createMemory(values);
        message.success('记忆已保存');
      }
      setEditorOpen(false);
      setEditingItem(null);
      await fetchList();
      if (categoryFilter !== 'ALL') {
        const all = await listMemories({});
        onCountChange?.(all.length);
      }
    } catch (err) {
      message.error(err instanceof Error ? err.message : '保存记忆失败');
    } finally {
      setSaving(false);
    }
  };

  /** 删除单条长期记忆并同步更新侧边栏总数 */
  const handleDelete = async (id: number) => {
    try {
      await deleteMemory(id);
      message.success('已删除');
      setMemories((prev) => {
        const next = prev.filter((item) => item.id !== id);
        if (categoryFilter === 'ALL') {
          onCountChange?.(next.length);
        }
        return next;
      });
      if (categoryFilter !== 'ALL') {
        const all = await listMemories({});
        onCountChange?.(all.length);
      }
    } catch (err) {
      message.error(err instanceof Error ? err.message : '删除失败');
    }
  };

  /** 一键清空当前用户的全部长期记忆 */
  const handleClearAll = async () => {
    try {
      await clearMemories();
      setMemories([]);
      onCountChange?.(0);
      message.success('已清空全部长期记忆');
    } catch (err) {
      message.error(err instanceof Error ? err.message : '清空失败');
    }
  };

  return (
    <Drawer
      title={
        <div className="asm-memory-drawer__title">
          <BookOutlined />
          <span>我的长期记忆</span>
          <span className="asm-sidebar__count-pill">{memories.length}</span>
        </div>
      }
      width={440}
      open={open}
      onClose={onClose}
      extra={
        <Space size={6}>
          <Button type="primary" size="small" icon={<PlusOutlined />} onClick={openCreateForm}>
            新增
          </Button>
          {memories.length > 0 && (
            <Popconfirm
              title="确定清空全部长期记忆吗？"
              description="清空后不可恢复，新会话将不再自动召回旧偏好"
              okText="清空"
              cancelText="取消"
              okButtonProps={{ danger: true }}
              onConfirm={handleClearAll}
            >
              <Button size="small" type="text" danger>
                清空
              </Button>
            </Popconfirm>
          )}
        </Space>
      }
    >
      <div className="asm-memory-drawer">
        <Text type="secondary" style={{ fontSize: 12.5, display: 'block', marginBottom: 14 }}>
          智能体在每轮对话前会自动检索相关记忆；你也可以在这里手动维护常用地址、坐标或出行偏好。
        </Text>

        <Segmented
          block
          size="small"
          value={categoryFilter}
          onChange={(val) => setCategoryFilter(val as 'ALL' | MemoryCategory)}
          options={[
            { label: '全部', value: 'ALL' },
            { label: '常用地点', value: 'LOCATION' },
            { label: '出行偏好', value: 'PREFERENCE' },
            { label: '收藏事实', value: 'FACT' },
          ]}
          style={{ marginBottom: 14 }}
        />

        {editorOpen && (
          <div className="asm-memory-editor">
            <Form form={form} layout="vertical" size="small" onFinish={handleSubmit}>
              <Space style={{ width: '100%', justifyContent: 'space-between' }} align="start">
                <Form.Item
                  name="category"
                  label="分类"
                  rules={[{ required: true }]}
                  style={{ width: 150, marginBottom: 10 }}
                >
                  <Select
                    options={[
                      { label: '常用地点', value: 'LOCATION' },
                      { label: '出行偏好', value: 'PREFERENCE' },
                      { label: '收藏事实', value: 'FACT' },
                    ]}
                  />
                </Form.Item>
                <Form.Item
                  name="importance"
                  label="重要度 (1-5)"
                  style={{ width: 110, marginBottom: 10 }}
                >
                  <InputNumber min={1} max={5} style={{ width: '100%' }} />
                </Form.Item>
              </Space>

              <Form.Item
                name="title"
                label="标题（同分类同名将自动覆盖）"
                rules={[{ required: true, message: '请输入简短标题' }]}
                style={{ marginBottom: 10 }}
              >
                <Input placeholder="例如：家、公司、通勤偏好" maxLength={120} />
              </Form.Item>

              <Form.Item
                name="content"
                label="记忆内容"
                rules={[{ required: true, message: '请输入记忆内容' }]}
                style={{ marginBottom: 10 }}
              >
                <Input.TextArea
                  rows={3}
                  maxLength={1000}
                  placeholder="例如：上海市浦东新区陆家嘴（121.4953,31.2419），下班优先骑行"
                />
              </Form.Item>

              <Form.Item name="tags" label="标签（逗号分隔，可选）" style={{ marginBottom: 12 }}>
                <Input placeholder="例如：家,回家,浦东新区" maxLength={255} />
              </Form.Item>

              <Space>
                <Button type="primary" htmlType="submit" loading={saving}>
                  {editingItem ? '保存修改' : '保存记忆'}
                </Button>
                <Button
                  onClick={() => {
                    setEditorOpen(false);
                    setEditingItem(null);
                  }}
                >
                  取消
                </Button>
              </Space>
            </Form>
          </div>
        )}

        {loading ? (
          <div style={{ textAlign: 'center', padding: '40px 0' }}>
            <Spin />
          </div>
        ) : memories.length === 0 ? (
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description="暂无长期记忆，可在对话中让助手“记住我家地址”或点击右上角新增"
            style={{ marginTop: 36 }}
          />
        ) : (
          <div className="asm-memory-list">
            {memories.map((item) => {
              const meta = CATEGORY_META[item.category] || CATEGORY_META.FACT;
              return (
                <div key={item.id} className="asm-memory-card">
                  <div className="asm-memory-card__head">
                    <div className="asm-memory-card__title-wrap">
                      <span className="asm-memory-card__badge">
                        {meta.icon}
                        <span>{meta.label}</span>
                      </span>
                      <Text strong className="asm-memory-card__title">
                        {item.title}
                      </Text>
                    </div>
                    <Space size={2}>
                      <Button
                        type="text"
                        size="small"
                        icon={<EditOutlined />}
                        onClick={() => openEditForm(item)}
                      />
                      <Popconfirm
                        title="确定删除这条记忆吗？"
                        okText="删除"
                        cancelText="取消"
                        okButtonProps={{ danger: true }}
                        onConfirm={() => handleDelete(item.id)}
                      >
                        <Button type="text" size="small" danger icon={<DeleteOutlined />} />
                      </Popconfirm>
                    </Space>
                  </div>
                  <Paragraph
                    style={{ margin: '8px 0 6px', fontSize: 13, lineHeight: 1.55 }}
                    ellipsis={{ rows: 3, expandable: true, symbol: '展开' }}
                  >
                    {item.content}
                  </Paragraph>
                  <div className="asm-memory-card__foot">
                    <span>重要度 {item.importance}/5</span>
                    {item.tags && <span>标签：{item.tags}</span>}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </Drawer>
  );
};

export default MemoryDrawer;
