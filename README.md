# Wallace WhoCool

华莱士弧酷 Web 应用项目。

本项目采用前后端分离架构，基于 Java 和 TypeScript 构建，致力于实现现代化、易维护、可扩展的 Web 应用。

## 技术栈

### 后端

- Java 21
- Spring Boot
- Gradle
- MyBatis-Plus
- PostgreSQL

### 前端

- TypeScript
- Vue 3
- Vite
- Vue Router
- Pinia
- Element Plus
- Axios

## 项目结构

- `backend/` — 后端服务及 RESTful API
- `frontend/` — 前端 Web 应用
- `docs/` — 开发文档与接口设计
- `README.md` — 项目说明文档

## 开发规范

- 采用前后端分离架构。
- 后端遵循 RESTful API 设计规范。
- 前端统一使用 TypeScript。
- 使用 Git 进行版本管理。
- 配置文件区分开发环境与生产环境。
- 保持代码结构清晰，便于维护和扩展。

## 项目状态

当前项目版本为 `1.2.1`，统一全站门店选择并按账号记忆，完善单行顶栏、头像菜单和独立修改密码弹窗；继续支持员工排班、跨周期复制及台账进货、销售、报废导入和调拨计算。

已实现 PostgreSQL 接入、登录和角色权限管理；公开注册已关闭，新账号由具备权限的管理员创建，详见 [后端说明](backend/README.md) 与 [前端说明](frontend/README.md)。

本版用户模块包含个人主页、账号自助维护、管理员创建/重置密码/封禁/删除用户，以及受保护的内置超级管理员，见 [用户模块说明与验证状态](docs/development/user-module.md)。

新增满意堡账号管理：每位用户可维护多个自己的满意堡账号、密码与备注，支持搜索和分页，详见 [满意堡账号管理](docs/development/manyibao-accounts.md)。

新增盘点与网页台账：由 Java 服务端获取满意堡盘点单和明细，在网页单元格中填写、计算并保存台账；每个满意堡账号的数据独立，详见 [盘点模块](docs/development/inventory.md)。

新增要货货单工作区：进入后按满意堡账号实时查询，支持按类型归类、筛选、刷新、多选货物汇总和数据库永久明细缓存，见 [要货货单](docs/development/demand.md)。

新增报废工作区：按满意堡账号获取报废单，支持分页、月份筛选、多选品类汇总和独立明细缓存，见 [报废单据](docs/development/scrap.md)。

新增销售查询：选择日期范围后实时获取并保存原始销售JSON，在“我的销售”管理历史记录，弹窗展示原材料耗用和原始数据，见 [销售实时查询](docs/development/sales.md)。

新增 Excel 工时计算：上传考勤原始记录，按既有规则计算工时、高低温补贴、夜宵与可选三薪工时，自动保存到“我的工时”，见 [工时模块](docs/development/work-hours.md)。

新增单页排班管理：员工姓名固定右侧，每人一条时间轴，支持拖动安排多个时段、跨周期复制当天时段、批量安排工作与休息、检查跨夜冲突、统计计划工时，并支持发布与撤回，见 [排班管理](docs/development/scheduling.md)。

要货功能的货物基础数据库已补充商品、物料、配方、配送换算与供应商台账，来源为 `database.xlsx`，详见 [货物数据库](docs/development/goods-catalog.md)。

接口和人工审查 入口见 [API 文档](docs/api/identity-and-access.md) 与 [账号权限设计](docs/architecture/identity-and-access.md)。

当前产品版本为 `1.2.1`，后端 `1.2.0`、前端 `1.2.1`，版本组合见 [release.json](release.json)，变更见 [更新记录](CHANGELOG.md)。

采用对外统一产品版本、前后端独立组件版本的管理方式，流程见 [版本与发布管理](docs/development/versioning.md)。

## 服务器部署

使用 Docker Compose 部署 Spring Boot 后端和 Node.js 前端静态服务，Nginx 与 PostgreSQL 沿用宿主机已有实例。复制根目录 `.env.example` 为 `.env`，填写数据库连接和首次管理员密码后执行 `docker compose up -d --build --wait --wait-timeout 180`。

前端默认端口为 `3000`，后端默认端口为 `8080`，均绑定宿主机回环地址；可通过配置开放前端端口直接访问，或由宿主机 Nginx 提供 HTTPS。前端服务同时代理 `/api`，支持完整业务访问。日志分别保存在 `log/backend`、`log/frontend`，级别与轮转参数均由 `.env` 配置，满意堡加密密钥由命名卷持久化。完整步骤见 [Docker Compose 部署](docs/development/deployment.md)。

## 许可

Private — All Rights Reserved.
