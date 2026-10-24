# Frontend

Vue 3 + TypeScript + Vite 前端应用，计划使用 Vue Router、Pinia、Element Plus 与 Axios。

当前仅建立目录与环境配置示例，尚未添加 package.json、Vite 配置或应用入口，暂不能安装依赖或启动。

## 目录约定

- `public/`：不经构建处理的静态资源。
- `src/api/`：接口请求封装。
- `src/assets/`：参与构建的图片、字体等资源。
- `src/components/`：可复用组件。
- `src/composables/`：组合式逻辑。
- `src/layouts/`：页面布局。
- `src/router/`：Vue Router 路由。
- `src/stores/`：Pinia 状态管理。
- `src/styles/`：公共样式与主题。
- `src/types/`：TypeScript 类型定义。
- `src/utils/`：公共工具。
- `src/views/`：路由页面。

## 环境配置

- `.env.development.example`：开发环境变量示例。
- `.env.production.example`：生产环境变量示例。
- 后续初始化 Vite 后，复制为对应的 `.env.development` / `.env.production` 并按需调整。
- `VITE_API_BASE_URL` 约定为前端 API 基础路径，开发代理与生产反向代理在后续配置。
- `VITE_` 变量会暴露给浏览器，请勿放置密码或服务端密钥。
