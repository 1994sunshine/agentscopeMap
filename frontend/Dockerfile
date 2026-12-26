# ============================================================
# Stage 1: Build Static Bundle with Node 22 + pnpm
# ============================================================
FROM node:22-alpine AS builder

WORKDIR /app

# 与当前 pnpm-lock.yaml (lockfileVersion 5.4) 保持精确版本一致
RUN corepack enable && corepack prepare pnpm@7.33.7 --activate

COPY package.json pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile

COPY . .

# 前端构建期可注入的公开环境变量（默认走同域 /api 代理）
ARG VITE_API_BASE_URL=/api
ARG VITE_DEFAULT_MAP_LNG=120.164052
ARG VITE_DEFAULT_MAP_LAT=30.254642
ARG VITE_DEFAULT_MAP_ZOOM=12
ARG VITE_TIANDITU_TK=
ARG VITE_CUSTOM_STYLE_URL=

ENV VITE_API_BASE_URL=${VITE_API_BASE_URL} \
    VITE_DEFAULT_MAP_LNG=${VITE_DEFAULT_MAP_LNG} \
    VITE_DEFAULT_MAP_LAT=${VITE_DEFAULT_MAP_LAT} \
    VITE_DEFAULT_MAP_ZOOM=${VITE_DEFAULT_MAP_ZOOM} \
    VITE_TIANDITU_TK=${VITE_TIANDITU_TK} \
    VITE_CUSTOM_STYLE_URL=${VITE_CUSTOM_STYLE_URL}

RUN pnpm build

# ============================================================
# Stage 2: Serve with Nginx (SSE Unbuffered Proxy + SPA)
# ============================================================
FROM nginx:1.27-alpine AS runtime

# 仅替换 BACKEND_UPSTREAM，避免误替换 Nginx 内置 $uri / $host 变量
ENV BACKEND_UPSTREAM=http://backend:9090 \
    NGINX_ENVSUBST_FILTER=^BACKEND_UPSTREAM$

COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
    CMD wget -qO- http://127.0.0.1/healthz || exit 1
