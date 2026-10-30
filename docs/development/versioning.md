# 版本与发布管理

## 管理方式

本仓库使用“对外统一产品版本，对内前后端独立组件版本”的方式。

产品版本代表一套经过验证的前后端组合，用于交付、发布说明和整体回滚。
组件版本只在组件自身发生变化时递增；仅修改前端时，不必为了保持数字相同而升级后端。
当前产品版本为 `1.0.1`，前后端均为 `1.0.1`，新增 Docker Compose 部署、Node.js 前端生产服务、文件日志及 GHCR 镜像发布；历史版本保留在更新记录中。

## 版本来源

| 文件 | 责任 |
| --- | --- |
| `release.json` | 产品目标版本，以及本次产品版本包含的前后端版本 |
| `backend/gradle.properties` | 后端构建版本，Gradle 自动读取 `version` |
| `frontend/package.json` | 前端组件版本，Vite 从中读取并展示版本 |
| `frontend/pnpm-lock.yaml` | 前端依赖锁定；与组件版本一并提交 |
| `frontend/server/package.json` / `pnpm-lock.yaml` | 前端生产服务版本与运行依赖；服务版本跟随前端组件 |
| `.env.example` 的 `IMAGE_TAG` | 与产品版本一致的默认部署镜像标签 |
| `CHANGELOG.md` | 产品版本的变更说明和组件组合 |

`release.json` 在开发分支上表示下一次计划发布的组合；已发布组合以不可变的 Git 标签为准。
产品与组件版本的数字可以不同。例如产品 `0.2.0` 可以由前端 `0.2.3` 和后端 `0.1.5` 组成。
发布前必须对该组合完成构建、测试与必要的联调，不能仅凭版本号推断兼容。

## 递增规则

采用 [Semantic Versioning 2.0.0](https://semver.org/lang/zh-CN/)：

- `MAJOR.MINOR.PATCH`：不兼容变更、新增兼容功能、兼容性修复。
- `-alpha.N`：早期开发验证；`-beta.N`：功能测试；`-rc.N`：候选发布。
- `0.x` 阶段接口尚未稳定，不兼容变化通过次版本递增并写入更新记录。
- `1.0.0` 起按公开接口兼容性管理主版本。
- 用户要求“提升小版本”时，默认递增PATCH，例如 `0.7.0` → `0.7.1`；用户指定的版本号优先。
- 普通代码提交不必立即增加版本；准备发布组件或产品时再调整版本。
- 发布后不移动、覆盖或删除已有版本标签，修复以新版本发布。

## Git 约定

- `main`：保持可构建的集成分支。
- `feat/<name>`、`fix/<name>`：短期功能或修复分支，完成后通过 PR 合并。
- 提交信息统一使用 `类型(范围)：中文说明`，保留英文类型与范围，例如 `feat(frontend)：新增页面`、`fix(backend)：修复参数校验`、`chore(release)：更新发布版本`。
- 不为每个版本创建长期分支；需要维护旧版本时再引入维护分支。
- 产品标签为 `v<version>`；组件标签为 `backend/v<version>` 与 `frontend/v<version>`。
- 同一次产品发布的标签固定在经过验证的提交上；组件没有变化时，沿用原组件标签，不重复创建。

## 本地校验与构建

在仓库根目录执行：

```powershell
node scripts/check-versions.mjs
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend build
.\backend\gradlew.bat -p backend clean build
```

检查脚本会验证版本格式、清单与组件版本一致性，并支持校验产品或组件标签：

```powershell
node scripts/check-versions.mjs --tag v0.7.2
node scripts/check-versions.mjs --tag backend/v0.7.1
node scripts/check-versions.mjs --tag frontend/v0.7.2
```

## 发布步骤

1. 仅更新有变化的组件版本，同时更新 `release.json` 的产品版本与组件组合。
2. 更新 `CHANGELOG.md`，记录功能变化、兼容性变化和组件版本。
3. 执行版本校验、前后端构建、后端测试及必要的页面联调。
4. 提交全部源代码、配置、锁文件和说明；不提交依赖目录或构建产物。
5. 为本次产品版本及发生变化的组件创建带注释标签。
6. 推送提交与本次标签；不使用强制推送。

首次工程版本的发布示例（后续发布替换为目标版本，更新版本和本地提交不等于发布）：

```powershell
git tag -a v0.1.0-alpha.1 -m "Wallace WhoCool 0.1.0-alpha.1"
git tag -a backend/v0.1.0-alpha.1 -m "Backend 0.1.0-alpha.1"
git tag -a frontend/v0.1.0-alpha.1 -m "Frontend 0.1.0-alpha.1"
git push --atomic origin main refs/tags/v0.1.0-alpha.1 refs/tags/backend/v0.1.0-alpha.1 refs/tags/frontend/v0.1.0-alpha.1
```

GitHub Actions 会在 `main` 推送、PR 和产品版本标签推送时执行版本检查、前后端构建及后端测试。
构建输出作为 Actions 附件保存 14 天。产品版本标签触发的工作流在全部检查及 Compose 登录验证通过后，将两个镜像推送至 GHCR；分支、PR 和手动触发不会发布镜像。不会自动部署服务器或创建 GitHub Release。
组件独立发布时，应先确认该组件提交已通过构建，再为其单独创建组件标签。

回滚产品时使用旧产品标签对应的代码或构建产物，整体恢复该标签记录的组件组合。
当前已采用 Flyway 管理 PostgreSQL 结构；回滚应用前必须验证新旧结构兼容性及数据恢复方案，不通过改写已执行迁移回滚数据库。
