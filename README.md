<div align="center">

# AgentScopeMap

**Open-Source GIS & Intelligent Map Agent Workspace powered by AgentScope Java 2.1 and MapLibre GL v5**

**English** · [简体中文](./README_ZH.md)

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

[Overview](#-overview) · [Key Features](#-key-features) · [Architecture](#-architecture) · [Built-in Tools](#-built-in-tools) · [Tech Stack](#-tech-stack) · [Quick Start](#-quick-start) · [Environment Variables](#-environment-variables) · [API Contract](#-api-contract)

<br />
<br />

<img src="./assets/preview-workspace.webp" alt="AgentScopeMap Workspace Preview" width="100%" />

</div>

---

## 📌 Overview

**AgentScopeMap** combines AgentScope Java 2.1 `ReActAgent`, Amap (Gaode Maps) REST APIs, and MapLibre GL v5 to enable natural-language geospatial search, neighborhood site scouting, multi-modal route planning, and live map control.

Core design principles:
- **Dual-Channel Output**: Tool outputs are automatically converted from `GCJ-02` to `WGS84` GeoJSON and pushed straight to the browser via SSE `map_action` events, while only compact text summaries return to the LLM to preserve context tokens.
- **Zero-Polling Viewport Awareness**: Every chat request attaches a live map snapshot (center, zoom, bounds, visible layers, and rendered overlay summary), appended dynamically via AgentScope `MiddlewareBase#onSystemPrompt` while keeping the static system prompt prefix stable for LLM Prefix Cache hits.
- **Independent & Cluster-Ready Deployment**: `backend/` and `frontend/` are cleanly decoupled for one-command Docker Compose orchestration or independent container deployment, with built-in multi-user isolation (Sa-Token JWT + Redis), Redis Pub/Sub cross-instance cancellation, observability, and rolling local logs.

---

## ✨ Key Features

- **Dual-Theme Minimalist Workspace**: Inspired by Antigravity (Porcelain Light) and Codex (Graphite Dark), with 1-click theme switching, automatic **OpenFreeMap Dark (Fiord)** vector basemap sync, frosted-glass map HUD, unified floating composer card, and a collapsible vertical-hairline tool execution trace.
- **Multi-Basemap & Overlay Replay**: Powered by MapLibre GL v5 with built-in zero-key basemaps (OpenFreeMap Liberty/Bright/Dark Fiord, Carto DarkMatter/Voyager, OSM) plus optional Tianditu and custom style URLs; multi-step POI calls support `append` marker stacking and coordinate self-healing, with automatic overlay replay across basemap switches and session history.
- **Streaming Agent & Context Management**: Driven by Java 21 virtual threads and native `JdkHttpTransport` with a singleton `ReActAgent` (bounded LRU/idle state-cache eviction + `ExecutionConfig` timeouts & exponential backoff retries), supporting separated thinking/text deltas, cluster-wide run cancellation (`/cancel` + Redis Pub/Sub), startup orphan-session recovery, PostgreSQL `JdbcAgentStateStore` persistence, a 15-turn hard cap, automatic sliding-window compaction, and lossless manual `/compact`.
- **Cross-Session Long-Term Memory**: Per-user isolated PostgreSQL structured memory (`LOCATION`, `PREFERENCE`, `FACT`) with relevance-gated recall, async batched hit tracking, controlled Agent tool writes, and a dedicated "Memory" drawer (extensible via `MemoryRetrievalStrategy` for future Embedding + pgvector retrieval).
- **Built-in Map Skills**: Built on AgentScope `ClasspathSkillRepository` + `DynamicSkillMiddleware` (with code execution disabled and per-turn narrowing via native `SkillFilter`), shipping `around-scout`, `commute-comparator`, and `trip-planner` with auto-activation or manual chip selection.
- **Production Hardening & Observability**: Alibaba Druid connection pool (with slow SQL logging), Micrometer + Prometheus + Grafana metrics, async rolling Logback logs (`traceId/userId/sessionId`), Redis artifact offloading for payloads > `200 KB`, and per-user rate limiting.

---

## 🏗️ Architecture

```mermaid
flowchart LR
    subgraph Frontend["Frontend (React 18 + Antd 5 + MapLibre GL v5)"]
        UI["Dual-Theme Chat Panel & Session Sidebar"]
        MAP["MapLibre Canvas & Frosted HUD"]
        SSE["fetch-event-source / Axios"]
    end

    subgraph Backend["Backend (Java 21 + Spring Boot 3.5 + AgentScope 2.1)"]
        AUTH["Sa-Token JWT + Redis Auth & Rate Limit"]
        CTRL["REST / SSE Controllers & Swagger UI"]
        SVC["MapAgentService (Virtual Threads + Singleton ReActAgent + Middleware/Skills)"]
        TOOLS["18 @Tools (Amap / Map Control / Long-Term Memory)"]
        GEO["GCJ-02 <-> WGS84 Conversion & GeoJSON"]
        OBS["Micrometer Prometheus & Logback"]
    end

    subgraph Storage["Storage & External Services"]
        PG["PostgreSQL 17 + PostGIS (Druid)"]
        REDIS["Redis (Cache / Tokens / Artifacts / PubSub Cancel)"]
        AMAP["Amap REST API"]
        LLM["DashScope / OpenAI-Compatible API (JdkHttpTransport)"]
    end

    UI -->|"POST /api/v1/chat/stream (mapContext + skillName)"| SSE
    MAP -.->|"Viewport & Overlay Snapshot"| UI
    SSE --> AUTH --> CTRL --> SVC
    SVC <--> LLM
    SVC --> TOOLS <--> AMAP
    TOOLS --> GEO
    GEO -->|"Compact Summary"| SVC
    GEO -->|"map_action (WGS84 GeoJSON)"| CTRL
    SVC <--> PG
    TOOLS <--> REDIS
    AUTH <--> REDIS
    SVC -.-> OBS
```

---

## 🧰 Built-in Tools

18 registered AgentScope `@Tool` methods (12 Amap geospatial/routing tools + 4 frontend map control tools + 2 long-term memory tools):

| Category | Tool Names | Capabilities |
| :--- | :--- | :--- |
| **Geocoding** | `amap_geocode` / `amap_regeocode` / `amap_ip_location` | Forward geocoding with map pins / reverse geocoding / IP location |
| **POI & Weather** | `amap_poi_search` / `amap_around_search` / `amap_poi_detail` / `amap_weather` | Keyword search / radius scouting / POI details / city weather forecast |
| **Routing** | `amap_driving` / `amap_walking` / `amap_bicycling` / `amap_transit` / `amap_distance` | Driving, walking, cycling, transit route rendering & batch distance matrix |
| **Map Control** | `map_get_state` / `map_get_style_summary` / `map_update_state` / `map_update_layer_style` | Read viewport & layer summaries / fly-to camera / update layer styles & visibility |
| **Long-Term Memory** | `record_to_memory` / `retrieve_from_memory` | User-scoped saving of frequent places & preferences / on-demand memory recall |

---

## 🛠️ Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Backend Core** | Java 21 LTS (Virtual Threads + `JdkHttpTransport`), Spring Boot `3.5.0`, AgentScope Java `2.1.0-beta2` |
| **Data & Cache** | PostgreSQL 17 + PostGIS, Alibaba Druid `1.2.24`, MyBatis-Plus `3.5.12`, Flyway, Redis (with in-memory fallback) |
| **Auth & API Docs** | Sa-Token `1.42.0` (JWT + Redis persistence), BCrypt, SpringDoc OpenAPI `2.8.8` (Swagger UI) |
| **Observability** | Micrometer + Prometheus + Grafana (optional profile), async rolling Logback logs (app + error split) |
| **Frontend Core** | React `18.3`, TypeScript `5.6`, Vite `5.4`, pnpm, Ant Design `5.21` (Light/Dark themes), Redux Toolkit `2.3` |
| **Mapping & SSE** | MapLibre GL `v5.6`, `@turf/turf` `7.2`, `@microsoft/fetch-event-source`, `react-markdown` |
| **Deployment** | Docker, Docker Compose, Nginx (unbuffered SSE reverse proxy) |

---

## 🚀 Quick Start

### Option 1: Docker Compose (Recommended)

Prerequisites: Docker & Docker Compose, plus an LLM API key and an Amap Web Service API key.

```bash
# 1. Copy env template and fill in LLM_API_KEY, AMAP_API_KEY, SA_TOKEN_JWT_SECRET, DB_PASSWORD
cp .env.example .env

# 2. Build and start PostgreSQL+PostGIS, Redis, Backend, and Frontend Nginx
docker compose up -d --build

# 3. Check container status and logs
docker compose ps
docker compose logs -f backend
```

Endpoints & operations:
- Web Workspace: `http://localhost:8080` (configurable via `FRONTEND_PORT`)
- Swagger UI: `http://localhost:9090/swagger-ui.html`
- Health Check: `http://localhost:9090/actuator/health`
- Local Log Directory: `./logs/backend/` (`agentscope-map-backend.log` & `agentscope-map-backend-error.log`; on Linux hosts run `mkdir -p logs/backend && chmod 777 logs/backend` before first mount)
- **Optional Monitoring Stack** (Prometheus + Grafana): run `docker compose --profile monitoring up -d`, then visit `http://localhost:9091` (Prometheus) and `http://localhost:3000` (Grafana) for JVM, Druid, active SSE streams, LLM token usage, tool latency, and Amap cache metrics (raw metrics: `http://localhost:9090/actuator/prometheus`)
- Stop stack: `docker compose down` (add `-v` to also remove database and Redis volumes)

### Option 2: Standalone Frontend & Backend Containers

Both `backend/` and `frontend/` ship independent `Dockerfile`s for separate builds and deployments:

```bash
# Build and run backend image
docker build -t agentscopemap-backend ./backend
docker run -d -p 9090:9090 --env-file .env agentscopemap-backend

# Build and run frontend image (point BACKEND_UPSTREAM to your backend URL)
docker build -t agentscopemap-frontend ./frontend
docker run -d -p 8080:80 -e BACKEND_UPSTREAM=http://<backend-host>:9090 agentscopemap-frontend
```

### Option 3: Local Source Development

Prerequisites: Java 21, Maven 3.9+, Node.js 20+, pnpm, PostgreSQL (with PostGIS), Redis (optional).

```sql
-- 1. Create database (PostGIS, schema, AgentScope state table, and demo accounts are auto-initialized via Flyway V1)
CREATE DATABASE agentscope_map;
```

```bash
# 2. Copy local config, fill in credentials, and start backend (port 9090)
cp backend/src/main/resources/application-local.yml.example backend/src/main/resources/application-local.yml
cd backend && SPRING_PROFILES_ACTIVE=local mvn spring-boot:run

# 3. Start frontend in a new terminal (port 5173)
cd frontend && pnpm install && pnpm dev
```

> On Windows PowerShell: `$env:SPRING_PROFILES_ACTIVE="local"; mvn spring-boot:run` (and `pnpm.cmd run dev` if execution policy blocks `pnpm.ps1`).  
> If using your own reverse proxy instead of the bundled Nginx image, disable response buffering for `/api/v1/chat/stream` (see [frontend/nginx.conf.template](./frontend/nginx.conf.template)).

### Default Demo Accounts

Flyway `V1` idempotently seeds 2 demo accounts for testing multi-user session and memory isolation (**change or disable these credentials in production**):

| Username | Password | Display Name |
| :--- | :--- | :--- |
| `admin` | `admin123` | System Admin |
| `demo` | `demo123` | Demo User |

### Database GUI Client (DBX Recommended)

For inspecting PostgreSQL tables and Redis caches, we recommend **[DBX](https://github.com/t8y2/dbx)**:
- Lightweight open-source client supporting PostgreSQL, Redis, and 100+ databases across Desktop (Windows / macOS / Linux), Docker Web, and CLI, with built-in AI and MCP Server support.
- Connect locally to `localhost:5432` (`agentscope_map`) and `localhost:6379`; when running via Docker Compose, uncomment the `ports` mapping under `postgres` / `redis` in [docker-compose.yml](./docker-compose.yml).

---

## ⚙️ Environment Variables

Templates: [Root .env.example](./.env.example) · [Frontend .env.example](./frontend/.env.example).

### Backend

| Variable | Default | Description |
| :--- | :--- | :--- |
| `SERVER_PORT` | `9090` | Backend HTTP port |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://localhost:8080` | Allowed CORS origins |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `5432` / `agentscope_map` | PostgreSQL connection target |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / empty | PostgreSQL credentials |
| `REDIS_ENABLED` | `true` | Enable Redis (`false` falls back to local memory) |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost` / `6379` / empty | Redis connection settings |
| `LLM_PROVIDER` | `openai` | `openai` (compatible API) or `dashscope` |
| `LLM_BASE_URL` / `LLM_MODEL` | DashScope OpenAI endpoint / `kimi-k2.5` | Model endpoint and name |
| `LLM_API_KEY` | Required | LLM API key |
| `LLM_STATE_STORE` | `jdbc` | AgentScope state store: `jdbc` (default) / `memory` |
| `LLM_MODEL_TIMEOUT_SECONDS` / `LLM_MODEL_MAX_ATTEMPTS` | `90` / `2` | Per-call model timeout (s) & max attempts (exponential backoff) |
| `LLM_TOOL_TIMEOUT_SECONDS` / `LLM_TOOL_MAX_ATTEMPTS` | `20` / `1` | Per-call tool timeout (s) & max attempts |
| `LLM_STATE_CACHE_MAX_ENTRIES` / `LLM_STATE_CACHE_IDLE_MINUTES` | `500` / `30` | Singleton `ReActAgent` state-cache slot cap & idle eviction window (min) |
| `APP_CONTEXT_MAX_TURNS` / `APP_CONTEXT_AUTO_COMPACT_TURNS` | `15` / `8` | Hard turn cap per session / auto-compaction turn threshold |
| `APP_MEMORY_ENABLED` / `APP_SKILLS_ENABLED` | `true` / `true` | Feature flags for long-term memory and skills (vector search planned for Phase 2) |
| `AMAP_API_KEY` | Required | Amap Web Service API key |
| `AMAP_COORD_CONVERT_TO_WGS84` | `true` | Automatically convert GCJ-02 to WGS84 |
| `SA_TOKEN_JWT_SECRET` | Dev default | JWT signing secret (required in production, 32+ chars recommended) |
| `SA_TOKEN_TIMEOUT_SECONDS` | `604800` | Token TTL in seconds (default 7 days) |
| `APP_RATE_LIMIT_ENABLED` / `APP_RATE_LIMIT_CHAT_PER_MINUTE` | `true` / `20` | Per-user chat requests per minute |
| `LOG_PATH` / `LOG_MAX_HISTORY_DAYS` | `./logs` (Docker `/app/logs`) / `14` | Local rolling log directory and retention days |

### Frontend & Docker

| Variable | Default | Description |
| :--- | :--- | :--- |
| `FRONTEND_PORT` | `8080` | Host port exposed by Docker Compose frontend |
| `BACKEND_UPSTREAM` | `http://backend:9090` | Upstream backend URL for frontend Nginx proxy |
| `PROMETHEUS_PORT` / `GRAFANA_PORT` | `9091` / `3000` | Exposed ports for optional monitoring profile |
| `VITE_API_BASE_URL` | `/api` | Frontend API base path |
| `VITE_BACKEND_PROXY_TARGET` | `http://localhost:9090` | Local Vite dev proxy target |
| `VITE_DEFAULT_MAP_LNG` / `VITE_DEFAULT_MAP_LAT` / `VITE_DEFAULT_MAP_ZOOM` | `121.495316` / `31.241910` / `12` | Default map center (Shanghai Oriental Pearl Tower) & zoom |
| `VITE_TIANDITU_TK` | Optional | Tianditu token (auto-pinned to top when provided) |
| `VITE_CUSTOM_STYLE_URL` | Optional | Custom MapLibre style URL (highest priority) |

---

## 📁 Project Structure

```text
agentscopeMap/
├── backend/                     # Spring Boot 3.5 + AgentScope 2.1
│   ├── Dockerfile               # Multi-stage Maven + JDK 21 backend image
│   └── src/main/
│       ├── java/com/agentscopemap/
│       │   ├── agent/           # Singleton ReActAgent factory, dynamic prompt middleware, streaming, SSE bridge, compaction
│       │   ├── client/          # Amap REST API client
│       │   ├── config/          # Sa-Token, Druid/MyBatis-Plus, AgentScope, Redis cancel Pub/Sub, executors, CORS
│       │   ├── controller/      # Auth / Session / ChatStream / Memory / Skill / Artifact
│       │   ├── gis/             # GCJ-02 <-> WGS84 coordinate conversion & GeoJSON builders
│       │   ├── metrics/         # Micrometer / Prometheus business metrics
│       │   ├── service/         # Auth, session, context, memory, skills, rate limit, cache, artifacts
│       │   └── tool/            # 18 tools (Amap geospatial / map control / long-term memory)
│       └── resources/
│           ├── db/migration/    # Flyway SQL initialization migration (V1)
│           ├── prompts/         # System prompt templates
│           ├── skills/          # Built-in AgentScope map skills (SKILL.md)
│           └── logback-spring.xml
├── frontend/                    # React 18 + TS + Antd 5 + MapLibre GL v5
│   ├── Dockerfile               # Multi-stage Node + Nginx frontend image
│   ├── nginx.conf.template      # Unbuffered SSE reverse proxy & SPA routing
│   └── src/
│       ├── apis/                # Axios, auth/session/memory/skill/artifact & SSE clients
│       ├── components/          # MapCanvas, ChatPanel, SessionSidebar, MemoryDrawer
│       ├── config/              # 5 built-in basemaps & default viewport config
│       ├── hooks/               # useMapInstance (with dark basemap sync), useAgentStream
│       ├── store/               # Redux Toolkit state slices
│       ├── theme/               # Antigravity Light × Codex Dark theme context
│       ├── utils/               # mapActionExecutor, geoHelper, mapRegistry
│       └── views/               # AuthPage, 3-pane MapAgentWorkspace
├── monitoring/                  # Prometheus scrape config & Grafana datasource provisioning
├── assets/                      # README workspace preview assets
├── docker-compose.yml           # PostGIS + Redis + Full-Stack + optional monitoring profile
├── .env.example                 # Environment variable template
├── README.md                    # English Documentation
├── README_ZH.md                 # Chinese Documentation
└── LICENSE                      # MIT License
```

---

## 🔌 API Contract

### REST API

| Method | Endpoint | Auth | Description |
| :--- | :--- | :---: | :--- |
| `POST` | `/api/v1/auth/register` | Public | Register a new account and issue JWT |
| `POST` | `/api/v1/auth/login` | Public | Login and return JWT + user profile |
| `GET` | `/api/v1/auth/me` | Bearer | Get current authenticated user profile |
| `POST` | `/api/v1/auth/logout` | Bearer | Logout and immediately revoke Redis token |
| `POST` / `GET` | `/api/v1/sessions` | Bearer | Create session / paginated session list (`limit`, `offset`) |
| `GET` / `DELETE` | `/api/v1/sessions/{id}/messages` · `/sessions/{id}` | Bearer | Fetch message & map action history / delete session |
| `GET` / `POST` | `/api/v1/sessions/{id}/context` · `/sessions/{id}/compact` | Bearer | Inspect turn/token context status / trigger manual compaction |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/v1/memories` · `/memories/{id}` | Bearer | Per-user cross-session long-term memory CRUD |
| `GET` | `/api/v1/skills` | Bearer | List available built-in map skills |
| `POST` | `/api/v1/chat/stream` | Bearer | Start SSE streaming chat (with `mapContext` & optional `skillName`) |
| `POST` | `/api/v1/chat/{sessionId}/cancel` | Bearer | Cancel an active agent run |
| `GET` | `/api/v1/artifacts/{artifactId}` | Bearer | Fetch offloaded large GeoJSON artifact |
| `GET` | `/actuator/health` · `/actuator/prometheus` | Public | Health check / Prometheus scrape endpoint |

### SSE Downstream Events

- `thinking` / `text_delta`: Streaming reasoning and assistant answer chunks
- `tool_start` / `tool_result`: Tool execution start metadata and compact result summaries (with exact server-side `durationMs`)
- `map_action`: Structured map commands (`FLY_TO`, `SET_VIEW`, `RENDER_MARKERS` (with `append` stacking), `RENDER_ROUTE`, `UPDATE_LAYER_STYLE`, `RENDER_POLYGON`, `LOAD_ARTIFACT`, `CLEAR_OVERLAYS`, `CLEAR_LAYERS`)
- `done` / `error`: Turn completion (with token usage) or error/cancellation notification

---

## 🧪 Testing & Build

```bash
# Backend unit & integration tests (in-memory H2, zero external dependencies)
cd backend && mvn test

# Frontend typecheck & production build
cd frontend && pnpm typecheck && pnpm build
```

---

## 📚 Learning Resources

New to **AgentScope Java**? These resources are helpful for understanding the underlying `ReActAgent`, tools, memory, and skills architecture used in this project:

- **AgentScope Java Systematic Tutorial (Community / 3rd-Party)**: [ybak/ai-tutorial — AgentScope Java Book](https://github.com/ybak/ai-tutorial/blob/main/books/agentscope-java/README.md) — A hands-on, structured guide to learning and building Java AI agents with AgentScope.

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

## 📄 License

This project is open-sourced under the [MIT License](./LICENSE).
