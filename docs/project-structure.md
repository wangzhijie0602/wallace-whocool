# 项目目录与约定

本目录骨架依据根目录 README 的技术栈和前后端分离约定建立。

```text
wallace-foxcool/
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/com/wallace/whocool/
│   │   │   │   ├── common/
│   │   │   │   ├── config/
│   │   │   │   ├── controller/
│   │   │   │   ├── service/impl/
│   │   │   │   ├── mapper/
│   │   │   │   ├── entity/
│   │   │   │   ├── dto/
│   │   │   │   └── vo/
│   │   │   └── resources/
│   │   │       ├── mapper/
│   │   │       ├── application.yml
│   │   │       ├── application-dev.yml
│   │   │       └── application-prod.yml
│   │   └── test/java/com/wallace/whocool/
│   └── README.md
├── frontend/
│   ├── public/
│   ├── src/
│   │   ├── api/
│   │   ├── assets/
│   │   ├── components/
│   │   ├── composables/
│   │   ├── layouts/
│   │   ├── router/
│   │   ├── stores/
│   │   ├── styles/
│   │   ├── types/
│   │   ├── utils/
│   │   └── views/
│   ├── .env.development.example
│   ├── .env.production.example
│   └── README.md
├── docs/
│   ├── api/
│   ├── architecture/
│   ├── development/
│   ├── project-structure.md
│   └── README.md
├── .editorconfig
├── .gitattributes
├── .gitignore
└── README.md
```

## 初始化范围

- 建立目录、模块说明和环境配置占位。
- 空目录使用 `.gitkeep` 保留，以便 Git 跟踪。
- 使用本地 Git 仓库管理项目，初始分支为 `main`。
- 此阶段没有应用入口、依赖声明或业务实现，不提供启动命令。

## 后续初始化顺序

1. 后端：建立 Gradle 构建、Java 21 工具链与 Spring Boot 启动类。
2. 数据访问：选定 MySQL 或 PostgreSQL，配置 MyBatis-Plus 与数据源。
3. 前端：初始化 Vue 3 + TypeScript + Vite，配置路由、状态管理、UI 组件与请求客户端。
4. 联调：确定 API 路径、跨域或代理策略，再补充开发启动与验证流程。

## 配置与版本管理

- 开发与生产环境分别管理配置；敏感值通过本地环境或部署环境注入。
- 环境变量示例纳入版本管理，本地实际 `.env` 文件不纳入版本管理。
- 依赖目录、构建产物、日志和编辑器个人配置已加入 `.gitignore`。
- 后续生成的 Gradle Wrapper 与前端依赖锁文件应纳入版本管理。
