# Wallace WhoCool

华莱士弧酷 Web 应用项目。

本项目采用前后端分离架构，基于 Java 和 TypeScript 构建，致力于实现现代化、易维护、可扩展的 Web 应用。

## 技术栈

### 后端

- Java 21
- Spring Boot
- Gradle
- MyBatis-Plus
- MySQL 8.4（InnoDB）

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

修改或审查代码前，先阅读 [AGENTS.md](AGENTS.md) 中对应模块的技能与注释要求。目录职责、规则适用范围和测试入口见 [项目目录与约定](docs/project-structure.md)。

## 项目状态

项目版本统一见根目录 [VERSION](VERSION)，精简盘点台账和工时详情页的顶部导航，保留品牌、门店选择和账号菜单；继续支持共享门店选择、员工排班和台账管理。

应用默认使用 MySQL 8.4，部署方式见 [Docker Compose 部署](docs/development/deployment.md)。已实现登录和角色权限管理，公开注册已关闭，新账号由具备权限的管理员创建，详见 [后端说明](backend/README.md) 与 [前端说明](frontend/README.md)。

本版用户模块包含个人主页、账号自助维护、管理员创建/重置密码/封禁/删除用户，以及受保护的内置超级管理员，见 [用户模块说明与验证状态](docs/development/user-module.md)。

新增满意堡账号管理：每位用户可维护多个自己的满意堡账号、密码与备注，支持搜索和分页，详见 [满意堡账号管理](docs/development/manyibao-accounts.md)。

新增盘点与网页台账：由 Java 服务端获取满意堡盘点单和明细，在网页单元格中填写、计算并保存台账；每个满意堡账号的数据独立，详见 [盘点模块](docs/development/inventory.md)。

盘点台账和腌制消耗支持[AI 分析](docs/development/ai-analysis.md)。未配置 DeepSeek 时仍可查看本地统计。开发进度见 [AI 待办清单](docs/development/ai-todo.md)。

新增要货货单工作区：进入后按满意堡账号实时查询，支持按类型归类、筛选、刷新、多选货物汇总和数据库永久明细缓存，见 [要货货单](docs/development/demand.md)。

新增报废工作区：按满意堡账号获取报废单，支持分页、月份筛选、多选品类汇总和独立明细缓存，见 [报废单据](docs/development/scrap.md)。

新增销售查询：选择日期范围后实时获取并保存原始销售JSON，在“我的销售”管理历史记录，弹窗展示原材料耗用和原始数据，见 [销售实时查询](docs/development/sales.md)。

新增 Excel 工时计算：上传考勤原始记录，按既有规则计算工时、高低温补贴、夜宵与可选三薪工时，自动保存到“我的工时”，见 [工时模块](docs/development/work-hours.md)。

新增单页排班管理：员工姓名固定右侧，每人一条时间轴，支持拖动安排多个时段、跨周期复制当天时段、批量安排工作与休息、检查跨夜冲突、统计计划工时，并支持发布与撤回，见 [排班管理](docs/development/scheduling.md)。

要货功能的货物基础数据库已补充商品、物料、配方、配送换算与供应商台账，PostgreSQL 历史数据来源为 `database.xlsx`，MySQL 新库需另行导入业务资料，详见 [货物数据库](docs/development/goods-catalog.md)。

接口和人工审查 入口见 [API 文档](docs/api/identity-and-access.md) 与 [账号权限设计](docs/architecture/identity-and-access.md)。

前端、后端和整个项目共用根目录 [VERSION](VERSION)，变更见 [更新记录](CHANGELOG.md)。

升级时只修改根目录版本文件，前后端构建自动使用相同版本，流程见 [版本与发布管理](docs/development/versioning.md)。

## 服务器部署

使用 Docker Compose 拉取 GitHub Actions 发布的前后端镜像，默认使用 `latest`。复制根目录 `.env.example` 为 `.env`，填写数据库地址、账号、密码、快代理提取链接和满意堡加密密钥。私有镜像需先登录 GHCR，再执行 `docker compose up -d --pull always --wait --wait-timeout 180`。

前端默认绑定宿主机 `127.0.0.1:3000`，由宿主机 Nginx 提供 HTTPS，也可按需开放前端端口。浏览器通过前端的 `/api` 访问 Compose 内部的后端。日志保存在 `log/backend` 和 `log/frontend`。完整步骤与密钥迁移见 [Docker Compose 部署](docs/development/deployment.md)。

## 许可

Private — All Rights Reserved.
