# 账号、会话与权限设计

## 范围和约定

实现登录、个人资料维护和权限管理。新账号通过管理员的用户管理创建。普通用户和新建管理员用邮箱登录。超级管理员使用可修改的用户名。
前端移除注册页面及调用，旧 `/register` 跳转到登录；后端移除注册创建逻辑，并通过 `SecurityConfig` 对 `/auth/register` 及其子路径设置 `denyAll`，有效 CSRF 或管理员身份均无法注册。已支持个人主页修改邮箱、显示名称和密码，管理员创建/重置密码/封禁/删除用户及个人额外授权。暂不包含邮箱验证、找回密码、第三方登录、多因素认证或自定义角色创建。

账号邮箱去除首尾空白并统一小写，作为登录名；密码不去除空白。显示名称为 2–40 个字符，密码为 12–128 个字符。
邮箱当前只是登录标识，不能视为已验证的联系方式。管理账号不要求绑定邮箱。

## 代码边界和 审查顺序

1. `backend/src/main/resources/db/migration/`：表结构、约束、内置角色与权限。
2. `mapper/`：显式参数绑定的 SQL。通过 MyBatis-Plus Boot 4 starter 接入；本阶段使用 MyBatis 映射，不添加通用 CRUD 抽象。
3. `service/UserAdministrationService`：在授权范围内创建账号和分配角色的事务。
4. `config/SecurityConfig`、`controller/AuthController`：密码校验、CSRF、登录会话保存。
5. `security/CurrentUserFilter`：每次请求重新检查账号状态和当前权限。
6. `service/UserAdministrationService`、`RoleAdministrationService`：角色和权限替换、管理员保护。
7. `config/AdminBootstrap`：显式创建受保护的初始管理员。
8. 前端 `api/`、`stores/auth.ts`、`router/`、`views/`：请求、会话状态、导航和页面，依赖方向保持单向。
9. `WallaceWhocoolApplicationTests`：真实 PostgreSQL、Cookie 和 HTTP 的集成测试。

实体只在内部使用；接口使用独立响应类型，密码哈希不会返回给浏览器。业务异常返回稳定错误码。
代码使用构造器注入，不使用字段注入、Lombok、通用 Service 基类或不必要的接口/实现配对。

## 数据模型

| 表 | 用途 |
| --- | --- |
| `app_users` | 登录名、可空邮箱、显示名称、密码哈希、启用状态、创建时间 |
| `app_roles` | 受保护角色 `SUPER_ADMIN`、初始角色 `ADMIN` 和 `USER` 及自定义角色 |
| `app_permissions` | 代码定义的操作权限 |
| `app_user_roles` | 用户到角色的多对多关系 |
| `app_role_permissions` | 角色到权限的多对多关系 |
| `app_user_permissions` | 额外授予单个用户的权限，与角色权限合并生效 |
| `spring_session` | Spring Session JDBC 会话及过期时间 |
| `spring_session_attributes` | 序列化的会话属性，随会话级联删除 |
| `flyway_schema_history` | Flyway 自动维护的迁移历史 |

主键由 PostgreSQL identity 生成，时间使用 `TIMESTAMPTZ`。用户名和邮箱使用数据库唯一约束处理并发创建账号。
关联表使用组合主键和外键，避免重复关联和无效引用。管理员创建账号和角色关联在同一事务内完成。

## 登录会话

采用 Spring Security + Spring Session JDBC，不额外引入 Redis 或浏览器本地存储中的登录令牌。
密码使用带随机盐的 PBKDF2 哈希，并保存编码器标识，方便以后升级。实际校验委托给 Spring Security 的认证提供器。

1. 浏览器请求 `/auth/csrf`，取得当前会话的 CSRF 请求头名和令牌。
2. 登录请求携带账号、密码、Cookie 和 CSRF 请求头。
3. 校验通过后轮换会话 ID、清除旧 CSRF 令牌并显式保存 SecurityContext。
4. 会话仅保存 `SessionPrincipal(id, username)` 和认证信息，不保存密码及密码哈希。
5. 后续请求从数据库恢复会话，并在授权之前重新读取当前账号状态和权限。
6. 退出登录删除服务端会话；禁用账号同时删除该账号的所有持久化会话。

Cookie 名为 `WALLACE_SESSION`，设置 `HttpOnly`、`SameSite=Lax`、`Path=/`，不主动设置持久化 Max-Age。
服务端会话空闲有效期为 8 小时。生产 profile 强制 `Secure`，需要通过 HTTPS 访问。
会话保存在数据库中，后端重启不主动清空会话；若以后修改序列化类型，应考虑清理旧会话或兼容迁移。

前端在每次写请求之前重新获取 CSRF 令牌，以正确处理登录、退出后的轮换。GET 请求不改变业务状态。
浏览器统一走同源 `/api` 代理，后端不开放任意来源的凭据跨域访问。

## 权限模型

| 权限 | 对应操作 |
| --- | --- |
| `users:read` | 分页查看、搜索用户 |
| `users:write` | 启用/禁用账号、替换用户角色；为分配角色可读取角色列表 |
| `roles:read` | 查看角色、权限清单 |
| `roles:write` | 修改角色名称和权限 |
| `roles:create` | 创建角色并绑定权限 |
| `roles:delete` | 删除未分配给用户的自定义角色 |

唯一的 SUPER_ADMIN 拥有全部权限，包括将来新增的权限。ADMIN 初始拥有用户和权限管理能力，USER 初始拥有业务模块权限。这两个初始角色与自定义角色使用同一套管理规则。
SUPER_ADMIN 的有效权限来自 `app_permissions` 全表。V48 清理其历史角色权限关联。
用户管理操作受操作者的有效权限范围约束，分配的角色也必须在该范围内。

业务权限包括 `inventory:access`、`demand:access`、`sales:access`、`scrap:access`、`marinade:access`、`work-hours:access`、`schedules:access` 和 `catalog:manage`。前端按权限显示导航与首页入口，拦截未授权页面访问。后端独立校验模块权限，门店数据仍按账号归属校验。
个人主页允许查看角色和有效权限，有 users:write 的账号可在层级和可授予范围内维护授权，普通用户不能自行提权。
每位用户至少有一个角色。自定义角色创建后可在用户管理中分配。角色仍有用户使用时，先调整这些用户的角色再删除。
给 `USER` 增加权限会影响所有持有该角色的用户，管理页面会明确提示。
读、写权限独立；要通过界面管理用户或权限，通常应同时分配对应的读写权限。

前端根据权限显示入口，后端在管理接口上独立使用 `@PreAuthorize` 校验，隐藏按钮不是授权边界。
首次进入应用时等待会话恢复；已有登录状态下，菜单切换不再等待远端会话查询。
导航完成后后台刷新身份和权限，并合并并发查询；确认会话失效或当前页面权限撤销时，跳转到登录页或概览。
网络故障仅展示可恢复的连接提示，保留已知登录状态；退出或重新登录会使旧查询失效，迟到响应不能恢复旧身份。

授权变更从已提交事务之后的新请求生效，不需要重新登录；已经进行中的请求不会被回溯取消。
账号禁用会删除全部会话，重新启用后必须重新登录。

账号资料、密码、用户状态、角色及授权变更使用同一条 SUPER_ADMIN 角色行锁，序列化低频写操作。
内置 admin 不可删除、改名、封禁或降权；不再统计最后一位管理员。应用层检查与数据库账号保护触发器共同防止误操作。
修改资料、密码、重置密码和状态变更会递增凭据版本并删除会话。请求校验版本，从而使并发保存回来的旧会话也无法继续使用。
数据库迁移只创建内置角色，不创建默认密码用户。V3 将已有 admin 管理员升级为受保护的超级管理员，保留密码，拒绝提升同名普通账号。
全新数据库首次启动时，后端创建超级管理员 `admin` 并一次性输出随机密码。后续启动按 SUPER_ADMIN 角色查找账号，并沿用现有凭据。

## 部署和边界

Flyway 启动时执行版本迁移；不启用自动基线、不清空旧表、不修改已有业务表。
第一次连接已有数据库前应核对同名表及迁移历史；正式上线时建议将迁移权限与应用运行权限分开。
测试创建单独的随机 schema，测试结束后仅清理这个 schema。

当前数据库连接未启用 TLS；生产部署应通过私网、隧道或受验证的 TLS 连接访问，并由 HTTPS 提供页面。
当前未实现登录限流，公网发布前应在网关配置相应限流；公开注册已关闭，密码找回和邮箱验证留待后续需求。
不把数据库密码、管理员初始密码或真实环境配置提交到仓库。

## 官方依据

- [MyBatis-Plus Boot 4 starter](https://baomidou.com/en/getting-started/)
- [Spring Security 会话显式保存与认证策略](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html)
- [Spring Security CSRF 与登录/退出后的令牌获取](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)
- [Spring Boot JDBC 会话](https://docs.spring.io/spring-boot/reference/web/spring-session.html)

## 中文注释与已执行迁移

项目自行编写的代码和配置使用中文说明性注释；类名、字段名、接口路径、工具指令和第三方授权声明保持原有形式。
Gradle Wrapper 等第三方脚本沿用上游注释，TypeScript 的三斜线类型引用也保留工具要求的语法。

V1/V2 已在正式数据库执行。Flyway 会记录迁移内容的校验值，修改历史脚本的注释同样可能导致后续启动校验失败，因此保留这些脚本的原始内容。
后续新建迁移直接使用中文注释，不通过改写历史脚本或修复校验记录来调整说明文字。

| 原注释位置 | 中文说明 |
| --- | --- |
| V1 文件开头 | 账号标识不区分大小写；密码仅保存加盐后的哈希。 |
| V1 会话表之前 | 使用 Spring Session JDBC 的 PostgreSQL 会话表结构，由 Flyway 统一负责建表。 |
| V2 文件末尾 | 公开注册固定分配 USER 角色，该角色初始不具有管理权限。 |

依据：[Flyway 版本迁移的不可变约定](https://documentation.red-gate.com/fd/versioned-migrations-273973333.html)。
