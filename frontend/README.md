# Frontend

Vue 3 + TypeScript + Vite 前端基础工程，已接入 Vue Router、Pinia、Element Plus 与 Axios。
首页提供后端连接检查，目前不包含业务页面。

## 环境与启动

- Node.js 24.15 或更高版本，当前构建使用 Node.js 24。
- pnpm 11.25.0，版本由 `package.json` 的 `packageManager` 固定。

在项目根目录执行：

```powershell
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend dev
```

默认访问 `http://localhost:5173`。停止服务使用 Ctrl+C。
先通过 `backend/start.bat` 启动后端，再在首页点击“检查连接”。

## 构建

```powershell
pnpm --dir frontend build
pnpm --dir frontend preview
```

构建命令先执行 TypeScript 检查，再输出静态文件到 `frontend/dist/`。
`preview` 只预览静态产物；与真实后端联调时使用 `dev`，或按生产部署要求配置反向代理。

## 环境配置

- `.env.development.example`：开发示例，可复制为 `.env.development`。
- `.env.production.example`：生产示例，可复制为 `.env.production`。
- `VITE_API_BASE_URL`：浏览器请求的 API 基础路径，默认 `/api`。
- `BACKEND_PROXY_TARGET`：仅用于 Vite 开发代理，默认 `http://127.0.0.1:8080`。

开发时 `/api/actuator/health` 会代理到后端 `/actuator/health`。
生产环境需要由 Web 服务器将 `/api/` 转发到后端并去掉 `/api` 前缀，同时为前端历史路由配置回退到 `index.html`。
Vite 的开发代理不会写入生产构建。

`VITE_` 变量会进入浏览器，请勿存放密码或服务端密钥。
实际 `.env` 文件不纳入 Git，示例和依赖锁文件纳入 Git。

## 目录

- `src/api/`：Axios 客户端及接口请求。
- `src/router/`：路由。
- `src/stores/`：Pinia 状态。
- `src/views/`：页面。
- `src/types/`：接口类型。
- `src/styles/`：公共样式。
- `components/`、`composables/`、`layouts/`、`utils/`、`assets/`：为后续开发保留的目录。

组件版本来自 `package.json`，产品组合见根目录 `release.json`。
完整发布约定见 [版本管理](../docs/development/versioning.md)。
