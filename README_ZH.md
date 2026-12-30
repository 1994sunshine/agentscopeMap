<div align="center">

# AgentScopeMap

**基于 AgentScope Java 2.1 与 MapLibre GL v5 的开源 GIS 地图智能体工作台**

[English](./README.md) · **简体中文**

<p>
  <img src="https://img.shields.io/badge/Java-21_LTS-181B22?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21" />
  <img src="https://img.shields.io/badge/Spring_Boot-3.5.0-6DB33F?style=flat-square&logo=springboot&logoColor=white" alt="Spring Boot 3.5.0" />
  <img src="https://img.shields.io/badge/AgentScope-2.1.0--beta2-2563EB?style=flat-square" alt="AgentScope 2.1.0-beta2" />
  <img src="https://img.shields.io/badge/React-18.3-181B22?style=flat-square&logo=react&logoColor=61DAFB" alt="React 18.3" />
  <img src="https://img.shields.io/badge/MapLibre_GL-v5.6-396CB2?style=flat-square" alt="MapLibre GL v5.6" />
  <img src="https://img.shields.io/badge/PostgreSQL-PostGIS-4169E1?style=flat-square&logo=postgresql&logoColor=white" alt="PostgreSQL PostGIS" />
  <img src="https://img.shields.io/badge/Docker-Compose-2496ED?style=flat-square&logo=docker&logoColor=white" alt="Docker Compose" />
  <img src="https://img.shields.io/badge/License-MIT-10B981?style=flat-square" alt="MIT License" />
</p>

[简介](#-简介) · [核心特性](#-核心特性) · [系统架构](#-系统架构) · [内置工具](#-内置工具) · [技术栈](#-技术栈) · [快速开始](#-快速开始) · [环境变量](#-环境变量) · [接口契约](#-接口契约)

<br />
<br />

<img src="./assets/preview-workspace.webp" alt="AgentScopeMap 工作台界面预览" width="100%" />

</div>

---

## 📌 简介

**AgentScopeMap** 融合 AgentScope Java 2.1 `ReActAgent`、高德地图 REST API 与 MapLibre GL v5，通过自然语言完成地理检索、周边选址、多模式路径规划与地图交互渲染。

核心设计：
- **双通道输出**：工具结果自动执行 `GCJ-02 → WGS84` 纠偏并封装为 GeoJSON，经 SSE `map_action` 直推前端绘制；仅向模型返回精简文本摘要，避免长坐标序列挤占上下文。
- **零轮询视口感知**：每轮请求自动附带当前地图视口（中心点、缩放、边界、可见图层与已绘制覆盖物摘要），通过 AgentScope `MiddlewareBase#onSystemPrompt` 动态追加至系统提示词，保持静态前缀稳定以提升 LLM Prefix Cache 命中率。
- **独立部署与多实例支持**：`backend/` 与 `frontend/` 完全解耦，支持 Docker Compose 一键编排或前后端独立容器部署；内置多用户隔离（Sa-Token JWT + Redis）、Redis Pub/Sub 跨实例任务取消、可观测监控与本地滚动日志。

---

## ✨ 核心特性

- **双主题极简工作台**：参考 Antigravity（浅色瓷白）× Codex（深色石墨）设计语言，支持一键切换浅/深主题并自动联动 **OpenFreeMap 暗夜矢量（Fiord）** 与浅色底图；内置毛玻璃地图 HUD、一体化悬浮输入卡片与可折叠竖向工具执行轨迹。
- **多底图与覆盖物重放**：基于 MapLibre GL v5，内置多套免 Key 底图（OpenFreeMap 矢量/简约白/暗夜、Carto 暗夜/Voyager、OSM），支持扩展天地图与自定义样式；多步 POI 检索支持 `append` 叠加渲染与坐标参数自愈，切换底图或历史会话时自动重放 AI 覆盖物。
- **流式智能体与上下文管理**：Java 21 虚拟线程 + 原生 `JdkHttpTransport` 驱动单例复用 `ReActAgent`（内置有界 LRU/空闲状态槽位驱逐、`ExecutionConfig` 超时与指数退避重试），支持思考/正文分流、跨实例任务中止（`/cancel` + Redis Pub/Sub）、重启自动恢复僵尸会话、PostgreSQL `JdbcAgentStateStore` 持久化、单会话 15 轮硬上限、自动滑窗摘要压缩与保真手动压缩。
- **跨会话长期记忆**：按 `user_id` 强隔离的 PostgreSQL 结构化记忆（常用地点、出行偏好、收藏事实），支持相关性门控召回、异步批量命中统计、Agent 工具受控写入及前端「我的记忆」抽屉管理（已预留二期 Embedding + pgvector 扩展接口）。
- **内置地图技能（Skills）**：基于 AgentScope `ClasspathSkillRepository` + `DynamicSkillMiddleware`（显式禁用代码执行，单轮技能限定由原生 `SkillFilter` 驱动），内置 `around-scout`（周边选址调研）、`commute-comparator`（多模式出行对比）、`trip-planner`（行程规划），支持自动按需激活或前端点选。
- **工程化与可观测**：Alibaba Druid 连接池（含慢 SQL 追踪）、Micrometer + Prometheus + Grafana 业务与系统指标、Logback 异步滚动日志（含 `traceId/userId/sessionId`）、超 `200 KB` 大产物 Redis 旁路拉取与单用户限流。

---

## 🏗️ 系统架构

```mermaid
flowchart LR
    subgraph Frontend["前端 (React 18 + Antd 5 + MapLibre GL v5)"]
        UI["双主题对话面板 & 会话栏"]
        MAP["MapLibre 地图画布 & 毛玻璃 HUD"]
        SSE["fetch-event-source / Axios"]
    end

    subgraph Backend["后端 (Java 21 + Spring Boot 3.5 + AgentScope 2.1)"]
        AUTH["Sa-Token JWT + Redis 鉴权与限流"]
        CTRL["REST / SSE 控制器 & Swagger UI"]
        SVC["MapAgentService (虚拟线程 + 单例 ReActAgent + 中间件/Skills)"]
        TOOLS["18 个 @Tool (高德 / 地图控制 / 长期记忆)"]
        GEO["GCJ-02 <-> WGS84 纠偏 & GeoJSON"]
        OBS["Micrometer Prometheus & Logback"]
    end

    subgraph Storage["存储与外部服务"]
        PG["PostgreSQL 17 + PostGIS (Druid)"]
        REDIS["Redis (缓存 / 令牌 / 大产物 / PubSub 取消)"]
        AMAP["高德 REST API"]
        LLM["DashScope / OpenAI 兼容 API (JdkHttpTransport)"]
    end

    UI -->|"POST /api/v1/chat/stream (mapContext + skillName)"| SSE
    MAP -.->|"视口与覆盖物快照"| UI
    SSE --> AUTH --> CTRL --> SVC
    SVC <--> LLM
    SVC --> TOOLS <--> AMAP
    TOOLS --> GEO
    GEO -->|"精简摘要"| SVC
    GEO -->|"map_action (WGS84 GeoJSON)"| CTRL
    SVC <--> PG
    TOOLS <--> REDIS
    AUTH <--> REDIS
    SVC -.-> OBS
```

---

## 🧰 内置工具

共注册 18 个 AgentScope `@Tool`（12 个高德查询导航 + 4 个前端地图控制 + 2 个长期记忆）：

| 分类 | 工具名 | 说明 |
| :--- | :--- | :--- |
| **定位编码** | `amap_geocode` / `amap_regeocode` / `amap_ip_location` | 地址转坐标并打点 / 坐标逆解析 / IP 归属地定位 |
| **POI 与天气** | `amap_poi_search` / `amap_around_search` / `amap_poi_detail` / `amap_weather` | 关键词检索 / 周边范围检索 / POI 详情 / 城市天气预报 |
| **路径规划** | `amap_driving` / `amap_walking` / `amap_bicycling` / `amap_transit` / `amap_distance` | 驾车、步行、骑行、公交路线绘制与批量距离测算 |
| **地图操控** | `map_get_state` / `map_get_style_summary` / `map_update_state` / `map_update_layer_style` | 读取视口与图层摘要 / 飞行定位 / 动态调整图层样式与显隐 |
| **长期记忆** | `record_to_memory` / `retrieve_from_memory` | 按当前用户受控写入地点与偏好 / 按需二次检索跨会话记忆 |

---

## 🛠️ 技术栈

| 模块 | 技术选型 |
| :--- | :--- |
| **后端核心** | Java 21 LTS（虚拟线程 + `JdkHttpTransport`）、Spring Boot `3.5.0`、AgentScope Java `2.1.0-beta2` |
| **数据与缓存** | PostgreSQL 17 + PostGIS、Alibaba Druid `1.2.24`、MyBatis-Plus `3.5.12`、Flyway、Redis（支持内存降级） |
| **鉴权与文档** | Sa-Token `1.42.0`（JWT + Redis 持久层）、BCrypt、SpringDoc OpenAPI `2.8.8`（Swagger UI） |
| **可观测与日志** | Micrometer + Prometheus + Grafana（可选编排）、Logback 异步滚动日志（常规 / 错误分流） |
| **前端核心** | React `18.3`、TypeScript `5.6`、Vite `5.4`、pnpm、Ant Design `5.21`（浅/深双主题）、Redux Toolkit `2.3` |
| **地图与流式** | MapLibre GL `v5.6`、`@turf/turf` `7.2`、`@microsoft/fetch-event-source`、`react-markdown` |
| **部署运维** | Docker、Docker Compose、Nginx（内置 SSE 零缓冲反代） |

---

## 🚀 快速开始

### 方式一：Docker Compose 一键部署（推荐）

前置要求：已安装 Docker 与 Docker Compose，并准备好大模型 API Key 与高德 Web 服务 API Key。

```bash
# 1. 复制环境变量并填写 LLM_API_KEY、AMAP_API_KEY、SA_TOKEN_JWT_SECRET、DB_PASSWORD
cp .env.example .env

# 2. 构建并后台启动（含 PostgreSQL+PostGIS、Redis、后端、前端 Nginx）
docker compose up -d --build

# 3. 查看服务状态与日志
docker compose ps
docker compose logs -f backend
```

常用入口与运维命令：
- 前端工作台：`http://localhost:8080`（可通过 `FRONTEND_PORT` 修改）
- Swagger UI：`http://localhost:9090/swagger-ui.html`
- 健康检查：`http://localhost:9090/actuator/health`
- 本地日志目录：宿主机 `./logs/backend/`（含 `agentscope-map-backend.log` 与 `agentscope-map-backend-error.log`；Linux 首次挂载建议先执行 `mkdir -p logs/backend && chmod 777 logs/backend`）
- **可选监控栈**（Prometheus + Grafana）：执行 `docker compose --profile monitoring up -d`，通过 `http://localhost:9091`（Prometheus）与 `http://localhost:3000`（Grafana）查看 JVM、Druid、SSE 活跃连接、Token 消耗、工具耗时与高德缓存命中率（原始指标：`http://localhost:9090/actuator/prometheus`）
- 停止服务：`docker compose down`（追加 `-v` 可一并清理数据库与 Redis 数据卷）

### 方式二：前后端独立 Docker 镜像部署

`backend/` 与 `frontend/` 各自维护独立 `Dockerfile`，支持分开构建、伸缩与发布：

```bash
# 构建并运行后端镜像
docker build -t agentscopemap-backend ./backend
docker run -d -p 9090:9090 --env-file .env agentscopemap-backend

# 构建并运行前端镜像（BACKEND_UPSTREAM 指向实际后端地址）
docker build -t agentscopemap-frontend ./frontend
docker run -d -p 8080:80 -e BACKEND_UPSTREAM=http://<backend-host>:9090 agentscopemap-frontend
```

### 方式三：本地源码开发

前置依赖：Java 21、Maven 3.9+、Node.js 20+、pnpm、PostgreSQL（含 PostGIS）、Redis（可选）。

```sql
-- 1. 创建数据库（PostGIS 扩展、业务表、AgentScope 状态表与默认演示账号由 Flyway V1 自动初始化）
CREATE DATABASE agentscope_map;
```

```bash
# 2. 复制本地配置并填写真实密钥后启动后端（默认 9090 端口）
cp backend/src/main/resources/application-local.yml.example backend/src/main/resources/application-local.yml
cd backend && SPRING_PROFILES_ACTIVE=local mvn spring-boot:run

# 3. 新开终端启动前端（默认 5173 端口）
cd frontend && pnpm install && pnpm dev
```

> Windows PowerShell 启动后端示例：`$env:SPRING_PROFILES_ACTIVE="local"; mvn spring-boot:run`；前端若遇脚本策略限制可使用 `pnpm.cmd run dev`。  
> 如使用自建 Nginx 反代而非自带前端镜像，请确保对 `/api/v1/chat/stream` 关闭缓冲（参考 [frontend/nginx.conf.template](./frontend/nginx.conf.template)）。

### 默认演示账号

首次启动 Flyway `V1` 会幂等写入 2 个演示账号，可用于直接登录体验多用户会话与记忆隔离（**生产部署后请务必修改或禁用默认密码**）：

| 用户名 | 密码 | 昵称 |
| :--- | :--- | :--- |
| `admin` | `admin123` | 系统管理员 |
| `demo` | `demo123` | 体验用户 |

### 数据库可视化客户端（推荐 DBX）

排查 PostgreSQL 表数据与 Redis 缓存推荐使用轻量级开源客户端 **[DBX](https://github.com/t8y2/dbx)**：
- 支持 PostgreSQL、Redis 等 100+ 数据库，提供桌面端（Windows / macOS / Linux）、Docker Web 与 CLI，并内置 AI 与 MCP Server 能力。
- 本地开发直连 `localhost:5432`（`agentscope_map`）与 `localhost:6379`；Docker Compose 部署只需取消 [docker-compose.yml](./docker-compose.yml) 中 `postgres` / `redis` 的 `ports` 注释即可从宿主机连接。

---

## ⚙️ 环境变量

参考模板：[根目录 .env.example](./.env.example) · [前端 .env.example](./frontend/.env.example)。

### 后端

| 变量 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `SERVER_PORT` | `9090` | 后端监听端口 |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://localhost:8080` | 允许跨域来源 |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `5432` / `agentscope_map` | PostgreSQL 地址与库名 |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / 空 | 数据库凭证 |
| `REDIS_ENABLED` | `true` | 是否启用 Redis（`false` 自动降级内存） |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost` / `6379` / 空 | Redis 连接配置 |
| `LLM_PROVIDER` | `openai` | `openai`（兼容协议）或 `dashscope` |
| `LLM_BASE_URL` / `LLM_MODEL` | DashScope OpenAI 端点 / `kimi-k2.5` | 模型接口地址与模型名 |
| `LLM_API_KEY` | 必填 | 大模型 API Key |
| `LLM_STATE_STORE` | `jdbc` | AgentScope 状态存储：`jdbc`（默认）/ `memory` |
| `LLM_MODEL_TIMEOUT_SECONDS` / `LLM_MODEL_MAX_ATTEMPTS` | `90` / `2` | 单次模型调用超时（秒）与最大尝试次数（指数退避重试） |
| `LLM_TOOL_TIMEOUT_SECONDS` / `LLM_TOOL_MAX_ATTEMPTS` | `20` / `1` | 单次工具调用超时（秒）与最大尝试次数 |
| `LLM_STATE_CACHE_MAX_ENTRIES` / `LLM_STATE_CACHE_IDLE_MINUTES` | `500` / `30` | 单例 `ReActAgent` 状态缓存槽位上限与空闲回收周期（分钟） |
| `APP_CONTEXT_MAX_TURNS` / `APP_CONTEXT_AUTO_COMPACT_TURNS` | `15` / `8` | 单会话轮次硬上限 / 自动压缩触发轮次阈值 |
| `APP_MEMORY_ENABLED` / `APP_SKILLS_ENABLED` | `true` / `true` | 长期记忆与内置技能总开关（向量检索预留为二期 TODO） |
| `AMAP_API_KEY` | 必填 | 高德 Web 服务 API Key |
| `AMAP_COORD_CONVERT_TO_WGS84` | `true` | 自动将 GCJ-02 转为 WGS84 |
| `SA_TOKEN_JWT_SECRET` | 开发默认值 | JWT 签名密钥（生产必填，建议 32 位以上） |
| `SA_TOKEN_TIMEOUT_SECONDS` | `604800` | 登录令牌有效期（秒，默认 7 天） |
| `APP_RATE_LIMIT_ENABLED` / `APP_RATE_LIMIT_CHAT_PER_MINUTE` | `true` / `20` | 单用户每分钟对话限流 |
| `LOG_PATH` / `LOG_MAX_HISTORY_DAYS` | `./logs`（Docker `/app/logs`）/ `14` | 本地滚动日志目录与归档保留天数 |

### 前端与 Docker

| 变量 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `FRONTEND_PORT` | `8080` | Docker Compose 暴露的前端宿主机端口 |
| `BACKEND_UPSTREAM` | `http://backend:9090` | 前端容器 Nginx 反向代理目标 |
| `PROMETHEUS_PORT` / `GRAFANA_PORT` | `9091` / `3000` | 可选监控栈暴露端口 |
| `VITE_API_BASE_URL` | `/api` | 前端接口前缀 |
| `VITE_BACKEND_PROXY_TARGET` | `http://localhost:9090` | 本地 Vite 开发代理地址 |
| `VITE_DEFAULT_MAP_LNG` / `VITE_DEFAULT_MAP_LAT` / `VITE_DEFAULT_MAP_ZOOM` | `121.495316` / `31.241910` / `12` | 默认地图中心（上海东方明珠塔）与缩放级别 |
| `VITE_TIANDITU_TK` | 可选 | 天地图 Token（配置后自动置顶） |
| `VITE_CUSTOM_STYLE_URL` | 可选 | 自定义 MapLibre 样式 URL（最高优先级） |

---

## 📁 项目结构

```text
agentscopeMap/
├── backend/                     # Spring Boot 3.5 + AgentScope 2.1
│   ├── Dockerfile               # 多阶段 Maven + JDK 21 后端镜像
│   └── src/main/
│       ├── java/com/agentscopemap/
│       │   ├── agent/           # 单例 ReActAgent 工厂、动态提示词中间件、流式执行、SSE 桥接、上下文压缩
│       │   ├── client/          # 高德 REST API 客户端
│       │   ├── config/          # Sa-Token、Druid/MyBatis-Plus、AgentScope、Redis 取消广播、线程池、CORS
│       │   ├── controller/      # Auth / Session / ChatStream / Memory / Skill / Artifact
│       │   ├── gis/             # GCJ-02 <-> WGS84 坐标纠偏与 GeoJSON 构建
│       │   ├── metrics/         # Micrometer / Prometheus 业务指标埋点
│       │   ├── service/         # 认证、会话、上下文、长期记忆、技能、限流、缓存、大产物
│       │   └── tool/            # 18 个工具（高德查询导航 / 地图控制 / 长期记忆）
│       └── resources/
│           ├── db/migration/    # Flyway SQL 初始化迁移脚本（V1）
│           ├── prompts/         # 系统提示词模板
│           ├── skills/          # 内置 AgentScope 地图技能（SKILL.md）
│           └── logback-spring.xml
├── frontend/                    # React 18 + TS + Antd 5 + MapLibre GL v5
│   ├── Dockerfile               # 多阶段 Node + Nginx 前端镜像
│   ├── nginx.conf.template      # SSE 零缓冲反代与 SPA 路由配置
│   └── src/
│       ├── apis/                # Axios、鉴权/会话/记忆/技能/产物、SSE 客户端
│       ├── components/          # MapCanvas、ChatPanel、SessionSidebar、MemoryDrawer
│       ├── config/              # 5 套内置底图与默认视口配置
│       ├── hooks/               # useMapInstance（含暗色底图联动）、useAgentStream
│       ├── store/               # Redux Toolkit 状态管理
│       ├── theme/               # Antigravity 浅色 × Codex 深色双主题上下文
│       ├── utils/               # mapActionExecutor、geoHelper、mapRegistry
│       └── views/               # 登录注册页、三栏地图工作台
├── monitoring/                  # Prometheus 抓取配置与 Grafana 数据源预置
├── assets/                      # README 界面预览图
├── docker-compose.yml           # PostGIS + Redis + 前后端 + 可选监控一键编排
├── .env.example                 # 环境变量模板
├── README.md                    # English Documentation
├── README_ZH.md                 # 简体中文文档
└── LICENSE                      # MIT License
```

---

## 🔌 接口契约

### REST API

| 方法 | 路径 | 鉴权 | 说明 |
| :--- | :--- | :---: | :--- |
| `POST` | `/api/v1/auth/register` | 公开 | 注册并签发 JWT |
| `POST` | `/api/v1/auth/login` | 公开 | 登录返回 JWT 与用户信息 |
| `GET` | `/api/v1/auth/me` | Bearer | 获取当前用户信息 |
| `POST` | `/api/v1/auth/logout` | Bearer | 退出并即时吊销 Redis 令牌 |
| `POST` / `GET` | `/api/v1/sessions` | Bearer | 创建会话 / 分页查询会话（`limit`, `offset`） |
| `GET` / `DELETE` | `/api/v1/sessions/{id}/messages` · `/sessions/{id}` | Bearer | 获取历史消息与地图快照 / 删除会话 |
| `GET` / `POST` | `/api/v1/sessions/{id}/context` · `/sessions/{id}/compact` | Bearer | 查询上下文轮次与压缩状态 / 手动触发压缩 |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/v1/memories` · `/memories/{id}` | Bearer | 当前用户跨会话长期记忆 CRUD |
| `GET` | `/api/v1/skills` | Bearer | 查询可用内置地图技能目录 |
| `POST` | `/api/v1/chat/stream` | Bearer | 发起 SSE 流式对话（携带 `mapContext` 与可选 `skillName`） |
| `POST` | `/api/v1/chat/{sessionId}/cancel` | Bearer | 中止运行中的对话任务 |
| `GET` | `/api/v1/artifacts/{artifactId}` | Bearer | 拉取外置大体积 GeoJSON 产物 |
| `GET` | `/actuator/health` · `/actuator/prometheus` | 公开 | 健康检查 / Prometheus 指标抓取 |

### SSE 下行事件

- `thinking` / `text_delta`：思考过程与正文流式分片
- `tool_start` / `tool_result`：工具调用开始与结果摘要（含服务端精确耗时 `durationMs`）
- `map_action`：结构化地图指令（`FLY_TO`、`SET_VIEW`、`RENDER_MARKERS`（支持 `append` 叠加）、`RENDER_ROUTE`、`UPDATE_LAYER_STYLE`、`RENDER_POLYGON`、`LOAD_ARTIFACT`、`CLEAR_OVERLAYS`、`CLEAR_LAYERS`）
- `done` / `error`：本轮完成（含 Token 统计）或异常/取消通知

---

## 🧪 测试与构建

```bash
# 后端单元测试与集成测试（H2 内存库，免外部依赖）
cd backend && mvn test

# 前端类型检查与生产构建
cd frontend && pnpm typecheck && pnpm build
```

---

## 📚 学习资源

如果想系统了解本项目底层所用的 **AgentScope Java**（`ReActAgent`、工具封装、记忆与技能等核心机制），推荐参考：

- **AgentScope Java 第三方系统教程**：[ybak/ai-tutorial — AgentScope Java 教程](https://github.com/ybak/ai-tutorial/blob/main/books/agentscope-java/README.md) — 面向 Java 开发者的 AgentScope 实战与体系化学习资料。

---

## ⭐ Star History

<a href="https://www.star-history.com/#1994sunshine/agentscopeMap&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=1994sunshine/agentscopeMap&type=Date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=1994sunshine/agentscopeMap&type=Date" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=1994sunshine/agentscopeMap&type=Date" />
  </picture>
</a>

---

## 📄 开源协议

本项目基于 [MIT License](./LICENSE) 开源。
