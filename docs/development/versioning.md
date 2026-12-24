# 版本与发布管理

## 唯一版本来源

根目录 `VERSION` 是整个项目唯一的版本号来源，一行语义化版本，例如 `1.2.6`。升级时只修改这个文件，前端页面版本与后端构建版本自动一起变化，不再维护独立组件版本。

- 后端 `build.gradle` 直接读取根目录 `VERSION`，JAR 文件名使用该版本。
- 前端 `vite.config.ts` 直接读取同一文件，注入页面显示的版本。
- 两个前端 `package.json` 仅管理依赖、命令与工具链，不再重复声明应用版本。
- GitHub Actions 从仓库根目录构建两个镜像，构建时包含 `VERSION`。Docker Compose 使用已发布的镜像启动服务。
- GitHub Actions 读取 `VERSION`，同时为两个发布镜像使用相同版本标签。可包含预发行后缀，整个版本最长 128 个字符，且不使用 `+build` 构建元数据。

已移除重复的 `release.json`、`backend/gradle.properties`，以及被根目录 `.dockerignore` 替代的组件级 Docker 忽略文件。依赖锁文件继续保留，它们用于可重复安装，不是应用版本文件。历史 `CHANGELOG.md` 中的组件组合保留，记录当时发布情况。

## 递增与发布

版本使用 `MAJOR.MINOR.PATCH`，分别表示不兼容变更、兼容功能新增和修复。用户要求“提升小版本”时默认递增 PATCH；指定版本优先。普通修改不自动提升版本。

1. 修改根目录 `VERSION`，更新 `CHANGELOG.md` 的变更说明。
2. 运行版本检查、前后端构建及必要测试。
3. 提交源代码、配置和说明，创建唯一的项目标签 `v<版本>`。
4. 推送提交和项目标签。发布后不覆盖或移动旧标签，修复以新版本发布。

不再创建 `backend/v*` 或 `frontend/v*` 标签。旧标签保留作为历史记录。

```sh
node scripts/check-versions.mjs
node scripts/check-versions.mjs --tag "v$(cat VERSION)"
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend build
(cd backend && ./gradlew build)
```

Windows 可直接编辑 `VERSION`，使用 `backend\gradlew.bat -p backend build` 构建后端。

## 构建与部署

面向 `main` 的 PR 或手动触发的普通构建会运行完整 CI，跳过产物上传、镜像发布和滚动标签同步。

GitHub Actions 在版本标签推送、指向 `main` 的 PR 和手动运行时构建并验证。发布时同时推送 `main` 和版本标签，仅版本标签触发构建。检查通过后，工作流将前后端版本镜像发布到 GHCR，再将各自的 `latest` 和兼容标签 `main` 指向相同的摘要。补跑旧版本时，只有与主分支 `VERSION` 一致的版本才能更新这两个标签。

可在 `main` 分支手动运行工作流并启用 `sync_main_image_tag`，将已发布的当前版本同步到 `latest` 和 `main` 镜像标签，无需重建。工作流仅在推送版本标签时上传构建附件，包含根目录 `VERSION`、前端静态文件和后端 JAR，保留 3 天。工作流不会自动部署服务器或创建 GitHub Release。

Compose 默认从 GHCR 拉取 `latest`。在根目录 `.env` 中将 `IMAGE_TAG` 设为具体版本可固定部署版本，也可在仓库根目录执行：

```sh
IMAGE_TAG=$(cat VERSION) docker compose up -d --pull always --wait --wait-timeout 180
```

回滚使用旧项目标签对应的完整前后端产物。数据库由 Flyway 管理，回滚应用前仍需确认结构兼容性，不改写已经执行的迁移。
