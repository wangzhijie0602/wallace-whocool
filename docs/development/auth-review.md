# 认证与权限：人工审查 和验证记录

本文保留 0.2.0-alpha 系列的历史验收记录。0.3.0-alpha.1 已通过 V3 引入固定超级管理员；0.4.0-alpha.1 通过 V4 新增满意堡账号管理。后续能力与验证分别见 [用户模块说明](user-module.md) 和 [满意堡账号管理](manyibao-accounts.md)，当前项目版本以根目录 VERSION 为准。

2026-10-31 起公开注册已关闭，历史记录中的注册流程不再适用。当前前端旧 `/register` 跳转登录，后端旧接口对所有身份禁止，新账号由用户管理创建，见 [当前认证接口](../api/identity-and-access.md)。

## 0.2.0-alpha.3 历史状态

本节记录的产品版本为 `0.2.0-alpha.3`，搭配后端 `0.2.0-alpha.2` 和前端 `0.2.0-alpha.2`。

正式 `public` schema 已完成 V1/V2 迁移，管理员 `admin` 已创建并验证登录。
2026-10-25 获得用户明确的“建表”授权后执行正式初始化；此前的自动审批限制已按授权解除。
测试只使用随机命名的隔离 schema，不将测试账号留在正式业务表中。

## 建议审查顺序

1. [数据模型和安全边界](../architecture/identity-and-access.md)：确认第一版范围和权限模型。
2. [V1 表结构](../../backend/src/main/resources/db/migration/V1__create_identity_and_session_tables.sql)：唯一约束、外键、索引和会话表。
3. [V2 内置授权](../../backend/src/main/resources/db/migration/V2__seed_builtin_roles_and_permissions.sql)：ADMIN 全部权限，USER 初始无管理权限。
4. 历史注册事务：原先原子写入账号和默认角色；该服务现已随公开注册关闭而移除。
5. [认证配置](../../backend/src/main/java/com/wallace/whocool/config/SecurityConfig.java) 和 [登录接口](../../backend/src/main/java/com/wallace/whocool/controller/AuthController.java)：密码编码、CSRF、会话 ID 轮换、显式保存上下文。
6. [实时授权过滤器](../../backend/src/main/java/com/wallace/whocool/security/CurrentUserFilter.java)：账号禁用和权限撤销对旧会话生效。
7. [用户管理事务](../../backend/src/main/java/com/wallace/whocool/service/UserAdministrationService.java)：校验账号归属和可分配角色，停用账号后删除旧会话。
8. [角色授权事务](../../backend/src/main/java/com/wallace/whocool/service/RoleAdministrationService.java)：保护固定的 SUPER_ADMIN，校验自定义角色和初始角色的权限及可分配清单。
9. [管理员引导](../../backend/src/main/java/com/wallace/whocool/config/AdminBootstrap.java)：首次生成随机密码、按角色幂等查找、拒绝提升同名普通账号。
10. [前端 HTTP 客户端](../../frontend/src/api/http.ts)、[会话状态](../../frontend/src/stores/auth.ts)、[路由](../../frontend/src/router/index.ts)：CSRF 刷新、401 处理、导航权限。会话查询的 401 由路由自行处理，避免重复重启导航。
11. [集成测试](../../backend/src/test/java/com/wallace/whocool/WallaceWhocoolApplicationTests.java)：真实 HTTP + Cookie + PostgreSQL，而非仅模拟服务。

完整请求响应、授权条件和错误码见 [接口文档](../api/identity-and-access.md)。

## 验证记录

- 后端编译和可执行 JAR 构建：通过。
- 前端 TypeScript 类型检查和 Vite 生产构建：通过，退出登录及原生复选框改动后均已重新构建通过。
- 第一轮 PostgreSQL 18.6 真实 HTTP 集成测试：10 项通过、0 跳过。
- 新增并发管理员保护和管理员引导幂等测试：通过；最终完整构建报告为 12 项通过、0 失败、0 错误、0 跳过。
- 实际 Chrome 浏览器验证：临时 schema 上 6 组流程全部通过，无页面脚本错误。覆盖注册及密码确认、普通用户导航限制、管理员登录和刷新恢复、用户列表/角色对话框/空搜索、旧会话中的授权撤销、退出和手机布局。
- 桌面和 390px 手机截图已本地保存并目视检查；浏览器断言未出现页面横向溢出。
- 验证证据位于本地 `tmp/auth-review/` 和 `backend/build/reports/tests/test/`；这些运行产物不提交到 Git。
- `git diff --check` 和产品/组件版本一致性检查：通过。
- 本地数据库配置及管理员初始密码文件：已确认被 Git 忽略。

测试的 PostgreSQL 版本来自实际连接查询。测试临时 schema 与正式 public 隔离。
CI 已配置独立 PostgreSQL 服务，尚未触发远端 CI；不能把本地通过写成远端 CI 已通过。

## 已执行的正式初始化

已对本地配置指定的业务数据库的 `public` schema 执行：

1. V1：创建 5 张账号/权限关联表和 2 张 Spring Session 表。
2. V2：创建 ADMIN、USER 两个角色和 4 个操作权限，向 ADMIN 关联全部权限。
3. Flyway 自动建立迁移历史表。
4. 根据被忽略的本地配置创建用户名和显示名称为 `admin` 的管理员，密码使用已生成的随机值。

正式初始化未导入浏览器测试用户，未删除已有数据库对象。
执行前已重新确认数据库业务表数量为 0。执行后只读核对了 8 张表、V1/V2 成功记录、ADMIN 的 4 个权限、USER 的 0 个初始管理权限，以及管理员的启用状态和密码哈希。
管理员初始密码保存在 `backend/admin-credentials.local.txt`，未提交到 Git。

## 手工复核前端

在隔离测试环境启动后：由管理员创建普通用户，再使用该账号登录。登录页没有注册入口，直接访问旧 `/register` 回到登录页；直接调用旧注册接口即使携带有效 CSRF 也不能创建账号。
普通用户不应看到管理入口，直接访问 `/users` 应回到概览。退出后应进入登录页，不能停留在空白账号概览。

用管理员登录，刷新页面后应保持会话。用户管理页应能搜索并打开角色设置。在隔离环境给测试角色授予 `users:manage` 后，其账号应可进入用户管理，只看到归自己管理的普通账号。
撤销该权限后，测试账号的原会话也不能继续访问管理接口。

在 390px 宽度检查登录和角色页面，页面本身不应出现横向滚动，用户表格可以在自己的容器内横向滚动。

角色和权限选择采用带明确文字标签的原生复选框；显示文字与可点击控件分离可读，避免依赖组件插槽在状态切换后的文字渲染。

隔离测试清理时正式 public 的表数量为 0；随后按用户授权完成正式初始化。临时测试 schema 已全部删除，测试进程和正式初始化验证进程均已停止。

正式初始化后额外验证：`admin` 登录、`/auth/me` 会话恢复、`/admin/users` 管理接口和退出登录均通过。已移除本地配置中的一次性管理员引导密码，初始密码仍保存在被 Git 忽略的 `backend/admin-credentials.local.txt`。

本版本已统一项目自有代码、样式和示例配置的说明性注释为中文；已执行迁移、第三方脚本及工具指令的保留规则见 [中文注释与已执行迁移](../architecture/identity-and-access.md#中文注释与已执行迁移)。

版本与注释整理复核：产品及前后端版本均为 `0.2.0-alpha.1`，前后端构建通过。中文注释调整前后 34 个后端与测试 class 文件的哈希完全一致；保留此前已通过的 12 项集成测试结果，不为纯注释修改重复运行数据库测试。

## 管理菜单跳转修复验证（0.2.0-alpha.2）

修复前，路由守卫在每次点击菜单时等待 `/auth/me`。真实环境中该请求耗时约 3.2 秒，查询未返回时页面保持原样，没有跳转反馈。
修复后，首次进入应用仍等待身份恢复，后续页面使用已知身份立即切换，并在后台刷新权限。并发刷新合并为一次请求，过期会话和撤销的权限仍会触发正确跳转。

- 已先运行修复前的慢查询用例，确认点击后仍停留在概览，能稳定捕获原问题。
- 修复后 6 项浏览器回归用例通过，覆盖慢查询、后台服务异常、权限撤销、会话过期、未登录访问和退出后的迟到响应。
- 前端类型检查、生产构建通过；测试源码和配置也纳入 TypeScript 检查。
- 真实后端验证中，用户管理、权限管理的菜单跳转耗时约 45–64 毫秒，后台会话和列表请求继续异步处理。
- 真实验证仅登录已有管理员、查看页面和退出，不创建业务账号、不修改角色权限，不执行数据库迁移。
- CI 已增加同组浏览器用例；远端 CI 是否通过以实际运行结果为准。

本地运行 `pnpm --dir frontend test:e2e` 可重复验证，测试使用模拟接口，不依赖数据库。

## 数据库迁移验证（2026-10-26）

已按用户授权将数据迁移到 `wallace-whocool` 数据库，使用同名数据库账号。
目标数据库和账号在迁移前已存在，连接验证成功，目标库为空。

- 使用项目现有 V1/V2 Flyway 迁移初始化目标表结构，迁移版本和校验值与原库一致。
- 在事务中复制全部 8 张表，包括 2 个用户、2 个角色、4 个权限、授权关联、会话及迁移历史。
- 提交前后均核对全部表的记录数和内容校验值，并核对自增序列状态，结果一致。
- 目标表的所有者为 `wallace-whocool`；原数据库保留，迁移前的数据及本地配置备份位于被忽略的 `tmp/database-migration/`。
- 本地 `backend/application-local.yml` 已切换到新数据库、账号和用户提供的密码；密码未写入受版本控制的文件。
- 后端构建及实际启动通过，健康检查和 Flyway 校验正常。
- 使用原管理员凭据验证登录、会话恢复、用户列表、角色和权限查询、退出及退出后的会话失效，全部通过。

验证未重设应用用户密码，临时验证服务已停止。

## 0.2.0-alpha.3 发布验证（2026-10-26）

- 产品版本为 `0.2.0-alpha.3`，后端为 `0.2.0-alpha.2`，前端沿用 `0.2.0-alpha.2`。
- 产品清单、组件版本及新产品和后端标签的版本检查通过。
- 前端 TypeScript 类型检查和生产构建通过，后端完整构建通过。
- 使用迁移后的数据库账号执行 12 项真实 PostgreSQL 与 HTTP 集成测试，全部通过，无失败、错误或跳过。
- 集成测试仅使用自行创建的随机 schema，测试结束自动清理。
- 已核对受版本控制的文件不包含数据库密码，本地配置与迁移备份仍被 Git 忽略。
