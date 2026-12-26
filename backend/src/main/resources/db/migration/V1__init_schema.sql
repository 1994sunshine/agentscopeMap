-- AgentScopeMap V1: 完整初始库表结构（PostgreSQL 17 + PostGIS 3.5）
-- 包含：PostGIS 扩展、多用户认证、会话与上下文压缩、消息与地图快照、跨会话长期记忆、
--       AgentScope 2.1 JDBC 状态持久化表以及 2 个默认演示账号（幂等写入）。

CREATE EXTENSION IF NOT EXISTS postgis;

-- ============================================================================
-- 1. 用户表（Sa-Token JWT + BCrypt 多用户认证）
-- ============================================================================
CREATE TABLE IF NOT EXISTS app_user (
    id            BIGSERIAL    PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL UNIQUE,
    nickname      VARCHAR(100) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    email         VARCHAR(128),
    status        VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE  app_user               IS '应用注册用户表';
COMMENT ON COLUMN app_user.id            IS '主键 ID';
COMMENT ON COLUMN app_user.username      IS '登录用户名（归一化小写唯一）';
COMMENT ON COLUMN app_user.nickname      IS '用户展示昵称';
COMMENT ON COLUMN app_user.password_hash IS 'BCrypt 加密后的密码哈希';
COMMENT ON COLUMN app_user.email         IS '用户邮箱（可选）';
COMMENT ON COLUMN app_user.status        IS '账号状态：ACTIVE（正常）/ DISABLED（禁用）';
COMMENT ON COLUMN app_user.created_at    IS '创建时间';
COMMENT ON COLUMN app_user.updated_at    IS '更新时间';

-- ============================================================================
-- 2. 对话会话表（归属用户、地图视口快照与 15 轮上下文压缩元数据）
-- ============================================================================
CREATE TABLE IF NOT EXISTS chat_session (
    id                     VARCHAR(64)  PRIMARY KEY,
    user_id                BIGINT       REFERENCES app_user(id) ON DELETE CASCADE,
    title                  VARCHAR(200) NOT NULL DEFAULT '新对话',
    status                 VARCHAR(32)  NOT NULL DEFAULT 'IDLE',
    last_map_context       JSONB,
    turn_count             INTEGER      NOT NULL DEFAULT 0,
    context_summary        TEXT,
    compacted_until_msg_id BIGINT,
    compacted_count        INTEGER      NOT NULL DEFAULT 0,
    last_compacted_at      TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE  chat_session                        IS '地图智能体对话会话表';
COMMENT ON COLUMN chat_session.id                     IS '会话 UUID 主键';
COMMENT ON COLUMN chat_session.user_id                IS '所属用户 ID（关联 app_user.id）';
COMMENT ON COLUMN chat_session.title                  IS '会话标题';
COMMENT ON COLUMN chat_session.status                 IS '会话运行状态：IDLE（空闲）/ RUNNING（执行中）';
COMMENT ON COLUMN chat_session.last_map_context       IS '最近一次上报的前端地图视口与图层快照（JSONB）';
COMMENT ON COLUMN chat_session.turn_count             IS '当前会话已完成问答轮次（受 max-turns 上限保护）';
COMMENT ON COLUMN chat_session.context_summary        IS '早期历史轮次压缩后的结构化中文摘要';
COMMENT ON COLUMN chat_session.compacted_until_msg_id IS '最近一次压缩覆盖到的最大消息 ID';
COMMENT ON COLUMN chat_session.compacted_count        IS '当前会话累计执行的上下文压缩次数';
COMMENT ON COLUMN chat_session.last_compacted_at      IS '最近一次上下文压缩时间';
COMMENT ON COLUMN chat_session.created_at             IS '创建时间';
COMMENT ON COLUMN chat_session.updated_at             IS '更新时间';

CREATE INDEX IF NOT EXISTS idx_chat_session_updated_at
    ON chat_session (updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_chat_session_user_updated
    ON chat_session (user_id, updated_at DESC);

-- ============================================================================
-- 3. 对话消息表（正文、深度思考、工具轨迹、地图指令快照与 Token 用量）
-- ============================================================================
CREATE TABLE IF NOT EXISTS chat_message (
    id                BIGSERIAL   PRIMARY KEY,
    session_id        VARCHAR(64) NOT NULL REFERENCES chat_session(id) ON DELETE CASCADE,
    role              VARCHAR(32) NOT NULL,
    content           TEXT,
    reasoning_content TEXT,
    tool_calls        JSONB,
    map_actions       JSONB,
    token_usage       JSONB,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE  chat_message                   IS '对话历史消息与地图指令快照表';
COMMENT ON COLUMN chat_message.id                IS '自增主键 ID';
COMMENT ON COLUMN chat_message.session_id        IS '所属会话 ID（关联 chat_session.id）';
COMMENT ON COLUMN chat_message.role              IS '消息角色：user / assistant';
COMMENT ON COLUMN chat_message.content           IS '消息正文内容（Markdown）';
COMMENT ON COLUMN chat_message.reasoning_content IS '大模型深度思考过程文本';
COMMENT ON COLUMN chat_message.tool_calls        IS '本轮工具调用轨迹明细（JSONB）';
COMMENT ON COLUMN chat_message.map_actions       IS '本轮下发的地图渲染指令快照（JSONB，用于重放）';
COMMENT ON COLUMN chat_message.token_usage       IS '本轮 Token 消耗统计（JSONB）';
COMMENT ON COLUMN chat_message.created_at        IS '创建时间';

CREATE INDEX IF NOT EXISTS idx_chat_message_session_id
    ON chat_message (session_id, id ASC);

-- ============================================================================
-- 4. 用户跨会话长期记忆表（按 user_id 强隔离）
-- TODO(Embedding): 二期如需开启向量语义检索，可新增 V2 迁移添加 embedding vector(1024) 列及 HNSW 索引
-- ============================================================================
CREATE TABLE IF NOT EXISTS user_memory (
    id               BIGSERIAL    PRIMARY KEY,
    user_id          BIGINT       NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    category         VARCHAR(32)  NOT NULL DEFAULT 'FACT',
    title            VARCHAR(120) NOT NULL,
    content          TEXT         NOT NULL,
    tags             VARCHAR(255),
    metadata         JSONB,
    importance       SMALLINT     NOT NULL DEFAULT 3,
    access_count     INTEGER      NOT NULL DEFAULT 0,
    last_accessed_at TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE  user_memory                  IS '用户跨会话长期记忆表（按 user_id 强隔离）';
COMMENT ON COLUMN user_memory.id               IS '主键 ID';
COMMENT ON COLUMN user_memory.user_id          IS '所属用户 ID（关联 app_user.id）';
COMMENT ON COLUMN user_memory.category         IS '记忆分类：LOCATION（常用地点）/ PREFERENCE（出行偏好）/ FACT（收藏与事实）';
COMMENT ON COLUMN user_memory.title            IS '记忆短标题（同用户同分类下唯一，用于去重覆盖）';
COMMENT ON COLUMN user_memory.content          IS '记忆正文描述';
COMMENT ON COLUMN user_memory.tags             IS '检索标签（逗号分隔）';
COMMENT ON COLUMN user_memory.metadata         IS '结构化扩展信息（如 WGS84 经纬度、城市名、别名）';
COMMENT ON COLUMN user_memory.importance       IS '重要度权重（1~5，数值越高召回优先级越高）';
COMMENT ON COLUMN user_memory.access_count     IS '被召回命中累计次数';
COMMENT ON COLUMN user_memory.last_accessed_at IS '最近一次被召回命中时间';
COMMENT ON COLUMN user_memory.created_at       IS '创建时间';
COMMENT ON COLUMN user_memory.updated_at       IS '更新时间';

CREATE INDEX IF NOT EXISTS idx_user_memory_user_category
    ON user_memory (user_id, category, updated_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uk_user_memory_user_cat_title
    ON user_memory (user_id, category, title);

-- ============================================================================
-- 5. AgentScope 2.1 JdbcAgentStateStore 会话状态持久化表（与 PostgresDialect 严格一致）
-- ============================================================================
CREATE TABLE IF NOT EXISTS agentscope_sessions (
    session_id  VARCHAR(255) NOT NULL,
    state_key   VARCHAR(255) NOT NULL,
    item_index  INT          NOT NULL DEFAULT 0,
    state_data  TEXT         NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0,
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (session_id, state_key, item_index)
);

CREATE INDEX IF NOT EXISTS agentscope_sessions_session_idx
    ON agentscope_sessions (session_id);

COMMENT ON TABLE  agentscope_sessions            IS 'AgentScope 2.1 ReActAgent 会话状态与推理记忆 JDBC 持久化表';
COMMENT ON COLUMN agentscope_sessions.session_id IS 'AgentScope 槽位会话标识';
COMMENT ON COLUMN agentscope_sessions.state_key  IS '状态键名称（含版本与列表哈希键）';
COMMENT ON COLUMN agentscope_sessions.item_index IS '列表状态项序号（单值状态固定为 0）';
COMMENT ON COLUMN agentscope_sessions.state_data IS 'JSON 序列化后的状态载荷';
COMMENT ON COLUMN agentscope_sessions.version    IS '乐观锁 CAS 版本号';
COMMENT ON COLUMN agentscope_sessions.created_at IS '创建时间';
COMMENT ON COLUMN agentscope_sessions.updated_at IS '最近更新时间';

-- ============================================================================
-- 6. 初始化 2 个默认演示账号（幂等写入，生产部署后请及时修改或禁用默认密码）
--    1) admin / admin123（系统管理员）
--    2) demo  / demo123 （体验用户）
-- ============================================================================
INSERT INTO app_user (username, nickname, password_hash, email, status)
VALUES
    ('admin', '系统管理员', '$2a$10$zmGSoX0kdzMC7QV3UnZuSOthzjoPP40d431pW9.HTjaWs.DgiYLVO', 'admin@agentscopemap.local', 'ACTIVE'),
    ('demo',  '体验用户',   '$2a$10$ovqMH2QSK4FLvLDSvoiRN.vrkP/tqArjrxtoKtKyfz6I9TvnJD6QO', 'demo@agentscopemap.local',  'ACTIVE')
ON CONFLICT (username) DO NOTHING;
