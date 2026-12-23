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
│   │   │       ├── db/mysql/
│   │   │       ├── db/migration/（PostgreSQL 回归）
│   │   │       ├── mapper/
│   │   │       ├── application.yml
│   │   │       ├── application-dev.yml
│   │   │       └── application-prod.yml
│   │   └── test/java/com/wallace/whocool/
│   ├── build.gradle
│   ├── settings.gradle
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
│   └── README.md
├── .agents/skills/
├── AGENTS.md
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
├── docker-compose.yml
├── docker-compose.mysql-dev.yml
├── .dockerignore
├── CHANGELOG.md
├── .editorconfig
├── .gitattributes
├── .gitignore
└── README.md
```

## 编码与审查

- 以 [AGENTS.md](../AGENTS.md) 和 [编辑器配置](../.editorconfig) 为准。后端使用两套 Java 技能的 Spring 和通用规则，阿里 Java 规约优先。应用默认使用 MySQL 8.4，历史 PostgreSQL 语句保留供回归。修改 Mapper 时检查方言选择、参数绑定和索引。
- 前端使用通用 TypeScript 和 JavaScript 规则，组件、路由与状态管理遵循 Vue 3、Vue Router 和 Pinia 的现有写法。React、Next.js 和 Quarkus 专用条款不适用。
- 审查时记录违反的规则、级别、文件和行号。修复并验证强制项，记录推荐项的例外理由，并按根规范核对本次改动中的注释。

## 测试入口

- 后端在 `backend/` 下运行 `./gradlew test`，Windows PowerShell 使用 `.\gradlew.bat test`。默认 PostgreSQL 集成测试使用独立测试库和 `TEST_DATABASE_URL`、`TEST_DATABASE_USERNAME`、`TEST_DATABASE_PASSWORD`。MySQL 使用独立的 `./gradlew mysqlIntegrationTest` 和 `MYSQL_DEV_*` 环境变量，CI 自动创建临时 MySQL 8.4 服务。配置见 [后端说明](../backend/README.md)。
- 在仓库根目录运行 `pnpm --dir frontend typecheck` 检查类型，运行 `pnpm --dir frontend test:e2e` 检查浏览器流程，运行 `pnpm --dir frontend/server test` 检查静态服务。全量构建与部署验证以 [CI 工作流](../.github/workflows/ci.yml) 为准。

## 配置与版本管理

- 开发与生产环境分别管理配置；敏感值通过本地环境或部署环境注入。
- 环境变量示例纳入版本管理，本地实际 `.env` 文件不纳入版本管理。
- 依赖目录、构建产物、日志和编辑器个人配置已加入 `.gitignore`。
- Gradle Wrapper 和前端 pnpm 依赖锁文件纳入版本管理。
- 项目版本、标签与构建校验见 [版本与发布管理](development/versioning.md)。
