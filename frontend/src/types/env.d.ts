// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_API_BASE_URL?: string;
  readonly VITE_BACKEND_PROXY_TARGET?: string;
  readonly VITE_DEFAULT_MAP_LNG?: string;
  readonly VITE_DEFAULT_MAP_LAT?: string;
  readonly VITE_DEFAULT_MAP_ZOOM?: string;
  readonly VITE_TIANDITU_TK?: string;
  readonly VITE_CUSTOM_STYLE_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
