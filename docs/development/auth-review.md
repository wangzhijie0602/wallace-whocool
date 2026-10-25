# 认证与权限：人工审查 和验证记录

## 当前状态

产品、后端与前端目标版本均为 `0.2.0-alpha.1`。

正式 `public` schema 已完成 V1/V2 迁移，管理员 `admin` 已创建并验证登录。
2026-10-25 获得用户明确的“建表”授权后执行正式初始化；此前的自动审批限制已按授权解除。
测试只使用随机命名的隔离 schema，不将测试账号留在正式业务表中。

## 建议 审查顺序

1. [数据模型和安全边界](../architecture/identity-and-access.md)：确认第一版范围和权限模型。
2. [V1 表结构](../../backend/src/main/resources/db/migration/V1__create_identity_and_session_tables.sql)：唯一约束、外键、索引和会话表。
3. [V2 内置授权](../../backend/src/main/resources/db/migration/V2__seed_builtin_roles_and_permissions.sql)：ADMIN 全部权限，USER 初始无管理权限。
4. [注册事务](../../backend/src/main/java/com/wallace/whocool/service/RegistrationService.java)：账号和默认角色原子写入，重复注册由数据库约束兜底。
5. [认证配置](../../backend/src/main/java/com/wallace/whocool/config/SecurityConfig.java) 和 [登录接口](../../backend/src/main/java/com/wallace/whocool/controller/AuthController.java)：密码编码、CSRF、会话 ID 轮换、显式保存上下文。
6. [实时授权过滤器](../../backend/src/main/java/com/wallace/whocool/security/CurrentUserFilter.java)：账号禁用和权限撤销对旧会话生效。
7. [用户管理事务](../../backend/src/main/java/com/wallace/whocool/service/UserAdministrationService.java)：替换角色、删除禁用账号会话、并发最后管理员保护。
8. [角色授权事务](../../backend/src/main/java/com/wallace/whocool/service/RoleAdministrationService.java)：拒绝修改 ADMIN，验证整个权限集合后替换。
9. [管理员引导](../../backend/src/main/java/com/wallace/whocool/config/AdminBootstrap.java)：显式初始密码、幂等创建、拒绝提升已有普通账号。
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

已对 `wallace-foxcool` 数据库的 public schema 执行：

1. V1：创建 5 张账号/权限关联表和 2 张 Spring Session 表。
2. V2：创建 ADMIN、USER 两个角色和 4 个操作权限，向 ADMIN 关联全部权限。
3. Flyway 自动建立迁移历史表。
4. 根据被忽略的本地配置创建用户名和显示名称为 `admin` 的管理员，密码使用已生成的随机值。

正式初始化未导入浏览器测试用户，未删除已有数据库对象。
执行前已重新确认数据库业务表数量为 0。执行后只读核对了 8 张表、V1/V2 成功记录、ADMIN 的 4 个权限、USER 的 0 个初始管理权限，以及管理员的启用状态和密码哈希。
管理员初始密码保存在 `backend/admin-credentials.local.txt`，未提交到 Git。

## 手工复核前端

在隔离测试环境启动后：注册一个普通用户，确认密码不一致会阻止提交；注册成功后用新账号登录。
普通用户不应看到管理入口，直接访问 `/users` 应回到概览。退出后应进入登录页，不能停留在空白账号概览。

用管理员登录，刷新页面后应保持会话。用户管理页应能搜索、打开角色设置；权限页给 USER 分配“查看用户”后，普通用户刷新应出现只读用户入口。
撤销该权限后，普通用户的原会话也不能继续访问管理接口。不要在正式环境用 USER 角色的全局授权做试验。

在 390px 宽度检查登录和角色页面，页面本身不应出现横向滚动，用户表格可以在自己的容器内横向滚动。

角色和权限选择采用带明确文字标签的原生复选框；显示文字与可点击控件分离可读，避免依赖组件插槽在状态切换后的文字渲染。

隔离测试清理时正式 public 的表数量为 0；随后按用户授权完成正式初始化。临时测试 schema 已全部删除，测试进程和正式初始化验证进程均已停止。

正式初始化后额外验证：`admin` 登录、`/auth/me` 会话恢复、`/admin/users` 管理接口和退出登录均通过。已移除本地配置中的一次性管理员引导密码，初始密码仍保存在被 Git 忽略的 `backend/admin-credentials.local.txt`。

本版本已统一项目自有代码、样式和示例配置的说明性注释为中文；已执行迁移、第三方脚本及工具指令的保留规则见 [中文注释与已执行迁移](../architecture/identity-and-access.md#中文注释与已执行迁移)。

版本与注释整理复核：产品及前后端版本均为 `0.2.0-alpha.1`，前后端构建通过。中文注释调整前后 34 个后端与测试 class 文件的哈希完全一致；保留此前已通过的 12 项集成测试结果，不为纯注释修改重复运行数据库测试。
