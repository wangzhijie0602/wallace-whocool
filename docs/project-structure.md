# 项目目录与约定

本目录骨架依据根目录 README 的技术栈和前后端分离约定建立。

```text
wallace-whocool/
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/com/wallace/whocool/
│   │   │   │   ├── WallaceWhocoolApplication.java
│   │   │   │   ├── common/
│   │   │   │   ├── config/
│   │   │   │   ├── security/
│   │   │   │   ├── controller/
│   │   │   │   ├── service/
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
│   ├── build.gradle
│   ├── settings.gradle
│   ├── start.bat / test.bat
│   ├── gradlew / gradlew.bat
│   ├── gradle/wrapper/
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
│   ├── package.json / pnpm-lock.yaml
│   ├── vite.config.ts / tsconfig*.json
│   ├── index.html
│   ├── .env.development.example
│   ├── .env.production.example
│   └── README.md
├── shared/china-regions.json
├── docs/
│   ├── api/
│   ├── architecture/
│   ├── development/
│   ├── project-structure.md
│   └── README.md
├── .github/workflows/ci.yml
├── scripts/check-versions.mjs
├── VERSION
├── .dockerignore
├── CHANGELOG.md
├── .editorconfig
├── .gitattributes
├── .gitignore
└── README.md
```

## 初始化范围

- 建立目录、模块说明和环境配置占位。
- 空目录使用 `.gitkeep` 保留，以便 Git 跟踪。
- 使用本地 Git 仓库管理项目，初始分支为 `main`。
- 后端已补充 Java 21、Spring Boot 4.1.2、Gradle Wrapper、启动类及健康检查集成测试，详见 [后端说明](../backend/README.md)。
- 前端已初始化 Vue 3、TypeScript、Vite、路由、状态管理和后端连接检查页面。
- 已接入 PostgreSQL、MyBatis-Plus、Flyway 和 Spring Session，并实现认证与权限接口；项目统一版本见根目录 `VERSION`。

## 后续初始化顺序

1. 后端基础工程：已完成 Gradle 构建、Java 21 工具链、Spring Boot 启动类与健康检查。
2. 数据访问：已接入 PostgreSQL、MyBatis-Plus、Flyway 迁移。
3. 前端基础工程：已完成 Vue 3 + TypeScript + Vite、路由、状态管理、UI 组件与请求客户端。
4. 联调：已采用同源 `/api` 代理和 Cookie 会话；认证接口、启动和验证流程见相关文档。

## 配置与版本管理

- 开发与生产环境分别管理配置；敏感值通过本地环境或部署环境注入。
- 环境变量示例纳入版本管理，本地实际 `.env` 文件不纳入版本管理。
- 依赖目录、构建产物、日志和编辑器个人配置已加入 `.gitignore`。
- Gradle Wrapper 和前端 pnpm 依赖锁文件纳入版本管理。
- 项目版本、标签与构建校验见 [版本与发布管理](development/versioning.md)。
