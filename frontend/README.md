# 前端

Vue 3 + TypeScript + Vite 前端基础工程，已接入 Vue Router、Pinia、Element Plus 与 Axios。
已实现登录、账号概览、用户管理和角色权限页面。公开注册页面及调用已移除，新账号由管理员创建。

已支持右上角个人主页入口、资料与密码维护、单用户授权及管理员用户维护，规则和验证状态见 [用户模块说明](../docs/development/user-module.md)。

所有登录用户均可通过“满意堡账号”管理自己的多个业务账号、密码及备注，见 [满意堡账号管理](../docs/development/manyibao-accounts.md)。

“盘点台账”支持选择满意堡账号、获取盘点明细、生成网页台账，以及填写、计算、保存和重新打开；每个账号独立展示，见 [盘点模块](../docs/development/inventory.md)。

## 环境与启动

- Node.js 24.15 或更高版本，当前构建使用 Node.js 24。
- pnpm 11.25.0，版本由 `package.json` 的 `packageManager` 固定。

在项目根目录执行：

```powershell
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend dev
```

默认访问 `http://localhost:5173`。停止服务使用 Ctrl+C。
先完成 [后端配置](../backend/README.md)，在 `backend/` 目录执行 `.\gradlew.bat bootRun` 启动后端，再访问前端登录页。

## Windows 快捷脚本

先安装上述 Node.js 与 pnpm，并执行一次依赖安装。
在 `frontend/` 内执行，也可以从任意目录使用脚本完整路径调用：

```powershell
.\start.bat
.\test.bat
.\build.bat
```

- `start.bat`：启动开发服务，默认端口 `5173`，Ctrl+C 停止。
- `test.bat`：运行现有 TypeScript 类型检查；目前没有配置单元测试框架。
- `build.bat`：执行类型检查并生成 `dist/` 生产构建。

三个脚本均保留命令退出码，并支持额外参数，例如 `start.bat --port 5174`。

脚本会检查 Node.js、pnpm 和本地依赖，失败时显示原因并等待按键，避免双击后窗口立即关闭。
自动化调用时可设置 `CI=1` 或 `WALLACE_NO_PAUSE=1`，跳过错误后的等待。
安装或配置 Node.js、pnpm 后请重新打开终端；首次缺少依赖时，在 `frontend/` 执行 `pnpm.cmd install --frozen-lockfile`。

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

服务器部署使用 `Dockerfile` 构建静态文件，由 `server/` 中的 Node.js 生产服务监听 `3000` 端口，支持历史路由回退、静态资源缓存和 `/api/` 同源代理。Compose 不运行 Nginx 或 PostgreSQL，宿主机已有 Nginx 可直接转发至前端端口。无需运行 Vite dev/preview。根目录 `.env` 控制前端服务日志级别与轮转，文件绑定至 `log/frontend`；浏览器 JavaScript 异常不自动上传。详见 [Docker Compose 部署](../docs/development/deployment.md)。

前端生产服务的依赖和锁文件单独维护在 `server/`，不会打入浏览器。验证命令为 `pnpm --dir frontend/server install --frozen-lockfile` 和 `pnpm --dir frontend/server test`；测试覆盖静态路由、资源缓存、API 请求体/Cookie/CSRF 转发、日志级别与敏感数据过滤，以及压缩轮转和保留数量。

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

页面版本直接读取根目录 `VERSION`，与后端及整个项目统一；两个 `package.json` 不再重复声明应用版本。
完整发布约定见 [版本管理](../docs/development/versioning.md)。

## 账号与权限页面

- `/login`：邮箱或管理员用户名登录；管理员登录名为 `admin`。
- `/register`：兼容旧地址，跳转到登录页，不提供注册表单。
- `/`：登录后的账号概览。
- `/schedules`：单页排班管理，姓名固定右侧，通过时间轴拖动创建、移动和调整多个工作时段；可跨排班周期复制给多位员工或多个日期，支持选择已有草稿、新建下个周期、追加、替换与跨夜检查，见 [排班管理](../docs/development/scheduling.md)。
- `/profile`：个人主页，维护显示名称、邮箱、密码，查看或按自身权限维护个人授权。
- `/users`：需要 `users:read`；创建、授权、重置密码、封禁/解封和删除另需 `users:write`。管理员账号仅由超级管理员维护。
- `/roles`：需要 `roles:read`；保存角色权限另需 `roles:write`。

会话由 HttpOnly Cookie 维护，不把登录令牌或密码放入 localStorage。
Axios 在写请求前自动获取 CSRF 令牌；首次打开页面时恢复会话，后续页面切换使用已知身份立即导航，并在后台刷新会话和权限。管理接口由后端再次授权。
401 会清除前端登录状态，403 显示权限或 CSRF 错误。断网会保留明确的连接错误提示。

初始管理员随机密码在 `backend/admin-credentials.local.txt`，该文件和实际数据库配置都不会进入 Git。
前端类型检查通过不代表接口或浏览器交互已通过；后端真实 HTTP 测试和前端浏览器验证结果见 审查文档。

- [接口说明](../docs/api/identity-and-access.md)
- [设计与 审查顺序](../docs/architecture/identity-and-access.md)

## 菜单跳转回归测试

浏览器测试使用独立的前端端口和模拟接口，不连接数据库，也不会创建正式账号。
首次运行时安装测试浏览器：

```powershell
pnpm --dir frontend exec playwright install chromium
pnpm --dir frontend test:e2e
```

本机已安装 Chrome 时，可以设置 `$env:PLAYWRIGHT_CHANNEL = 'chrome'` 后运行测试，省去浏览器下载。
测试端口默认为 `15173`，可通过 `PLAYWRIGHT_TEST_PORT` 调整；测试框架会自动启动和停止自己的前端服务。

覆盖会话查询缓慢时的管理菜单跳转、并发查询合并、后台服务异常、权限撤销、会话失效、未登录访问和退出后的迟到响应。
后端仍校验所有管理请求的权限；前端的即时跳转不代替接口授权。会话刷新失败时展示错误提示，不把网络故障直接当作退出登录。
