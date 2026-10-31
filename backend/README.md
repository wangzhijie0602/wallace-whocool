# 后端

Wallace WhoCool 后端使用 Java 21、Spring Boot 4.1.2、Gradle 9.8.2、MyBatis-Plus 和 PostgreSQL。
已实现账号密码登录、数据库持久化会话和角色权限管理。公开注册已关闭，旧 `/auth/register` 地址及其子路径在安全配置中对所有身份禁止访问，且不再包含注册创建逻辑。

已支持个人资料/密码维护、单用户授权、管理员创建/重置密码/封禁/删除用户，以及固定内置超级管理员，见 [用户模块说明](../docs/development/user-module.md)。

盘点模块使用 JDK HttpClient 对满意堡执行只读查询，通过 V5 保存按业务账号隔离的盘点与网页台账，V6 增加台账自定义名称；使用 BigDecimal 计算，不依赖 Python。接口和边界见 [盘点模块](../docs/development/inventory.md)。

V7/V8 增加并导入共享货物资料，涵盖商品、物料、配方、配送规格和供应商台账；后续要货计算可使用数据库查询视图，见 [货物基础数据库](../docs/development/goods-catalog.md)。

## 本地启动

需要 JDK 21 和可连接的 PostgreSQL。首次构建需联网下载 Gradle 和依赖。
默认在 `backend/` 目录启动，配置文件也从该目录读取。

1. 将 `application-local.example.yml` 复制为 `application-local.yml`。
2. 填写数据源和首次管理员密码，或通过下表中的环境变量注入。
3. 在 `backend/` 执行：

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
.\start.bat
```

macOS / Linux：

```sh
bash ./gradlew bootRun
```

默认后端地址为 `http://localhost:8080`，公开健康检查为 `/actuator/health`。
首次启动会由 Flyway 建表、初始化角色和权限；已完成的迁移不会重复执行。
启动现在依赖数据库，数据源不可用或迁移失败时启动失败，不会切换到内存模拟数据。

`application-local.yml` 被 Git 忽略。当前机器已配置实际数据源；管理员初始登录信息保存在同目录下被忽略的 `admin-credentials.local.txt`。
当前本地数据源为 `wallace-whocool`，使用同名数据库账号；数据库连接密码保存在被忽略的本地配置中。
复制示例文件仅用于新的开发环境，已有本地文件不要覆盖。

## 初始管理员

内置超级管理员登录名固定为 `admin`，每次启动确认其存在且启用。全新环境必须显式提供初始密码，否则拒绝启动；已有账号不会被重置。

```powershell
$env:APP_BOOTSTRAP_ADMIN_USERNAME = 'admin'
$env:APP_BOOTSTRAP_ADMIN_DISPLAY_NAME = 'admin'
$env:APP_BOOTSTRAP_ADMIN_PASSWORD = 'replace-with-a-random-password'
.\start.bat
```

密码长度为 12–128 字符。普通账号由具备 `users:write` 权限的账号通过用户管理创建，使用邮箱登录；角色分配继续遵循管理员层级和授权范围。
管理员创建后可移除初始密码配置；重启不会覆盖已有密码，也不会提升同名普通账号。V3 将现有内置 ADMIN 账号升级为 SUPER_ADMIN，保留原密码。只有 admin 可以管理其他管理员，账号本身不可被删除、封禁、改名或更改授权；自己的资料和密码通过个人主页维护。

## 环境配置

| 配置 | 说明 |
| --- | --- |
| `DATABASE_URL` | JDBC URL，如 `jdbc:postgresql://localhost:5432/wallace-whocool` |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | 数据库账号和密码 |
| `SPRING_PROFILES_ACTIVE` | 默认 dev，生产使用 prod |
| `SERVER_PORT` | 默认 8080 |
| `SESSION_COOKIE_SECURE` | 开发默认 false；prod 默认 true，可设为 false 用于 HTTP 联调 |
| `APP_BOOTSTRAP_ADMIN_USERNAME` | 内置超级管理员登录名，仅允许 admin |
| `APP_BOOTSTRAP_ADMIN_PASSWORD` | 显式设置后才创建管理员 |
| `APP_BOOTSTRAP_ADMIN_DISPLAY_NAME` | 管理员显示名称，默认 admin |
| `MANYIBAO_ENCRYPTION_KEY` | 满意堡密码加密密钥，Base64 编码的 32 字节；可使用独立密钥文件替代 |
| `MANYIBAO_KEY_FILE` | 默认 `./manyibao-accounts.key`，首次启动生成，后续复用；备份数据库时一并备份 |
| `MANYIBAO_PROXY_API_URL` | 快代理 getdps 的完整私有 HTTPS 链接，要求 `num=1&format=json&f_auth=1&f_loc=1`；无默认密钥，每账号持久绑定，仅故障时更换 |
| `BACKEND_LOG_LEVEL` / `BACKEND_ROOT_LOG_LEVEL` | 业务/框架日志级别，默认 info，支持 debug、warn、error 等 |
| `BACKEND_LOG_DIR` | 默认 `./log/backend`，保存 `application.log` 和 `archive/` 下的压缩归档 |
| `BACKEND_LOG_MAX_FILE_SIZE` / `BACKEND_LOG_MAX_HISTORY` / `BACKEND_LOG_TOTAL_SIZE_CAP` | 后端轮转大小、保留天数、归档总量，默认 20MB / 14 / 1GB |

本地文件支持相同的 Spring 配置项；当前本地连接使用环境变量占位符，显式设置环境变量可覆盖本机默认值。
示例数据库名和账号统一使用 `wallace-whocool`；已有环境的本地配置或环境变量应填写实际数据库名和账号。
生产通过同源 HTTPS 反向代理访问。浏览器 `/api/` 代理至后端并去掉前缀，保留 Cookie 和 CSRF 请求头。

发往满意堡的 HTTPS 请求统一使用按账号持久绑定的快代理 CONNECT 出口，移动端与销售 BI 共用该账号的代理。代理自身 Basic 认证仅发给代理，认证加密保存；提取接口不发送满意堡凭据。故障时重建登录会话，最多尝试三次，不关闭证书或域名校验；详见 [账号固定代理](../docs/development/manyibao-proxy.md)。

Docker 镜像使用 Java 21 多阶段构建，运行时以普通用户启动 JVM；Compose 已配置健康检查、日志绑定目录和持久化密钥卷。完整步骤见 [服务器部署](../docs/development/deployment.md)。

## 测试和构建

集成测试使用真实 PostgreSQL；指定 `TEST_DATABASE_URL` 后创建随机 `auth_it_…` schema，自动迁移并执行真实 HTTP 请求。
测试最后只删除它自己创建的 schema，不清理 public 下的业务数据。测试账号需要具有创建 schema 的权限。

```powershell
$env:TEST_DATABASE_URL = 'jdbc:postgresql://localhost:5432/wallace_test'
$env:TEST_DATABASE_USERNAME = 'wallace_test'
$env:TEST_DATABASE_PASSWORD = 'your-test-database-password'
.\test.bat
.\gradlew.bat clean build
```

未设置 `TEST_DATABASE_URL` 时，数据库集成测试跳过；不能把跳过视为认证流程通过。
CI 启动独立 PostgreSQL 服务并设置这些变量，强制运行集成测试。

覆盖注册接口禁用且不写入账号、登录错误和会话轮换、CSRF、权限越权、已有会话上的授权撤销、封禁后的会话删除、超级管理员保护、管理员层级、自助资料与密码维护和参数校验。注册禁用验证携带有效 CSRF，覆盖匿名、普通用户、ADMIN 和 SUPER_ADMIN。最新验证状态见用户模块说明，不将未执行的数据库用例记为通过。
报告位于 `build/reports/tests/test/index.html`。构建输出位于 `build/libs/`。

Windows 的 `start.bat` 和 `test.bat` 支持额外 Gradle 参数并保留退出码，例如：

```powershell
.\start.bat --args="--server.port=8081"
.\test.bat --rerun-tasks
```

停止服务使用 Ctrl+C；也可直接运行构建生成的可执行 JAR。

## 代码与接口

- `controller/`：JSON API 和方法权限声明。
- `service/`：用户和角色管理事务。
- `mapper/`：MyBatis 参数化 SQL。
- `entity/`、`dto/`、`vo/`：内部数据、入参、对外响应。
- `security/`、`config/`：会话身份、实时权限、框架配置和管理员引导。
- `common/`：公共参数限制、账号规范化与统一异常响应。
- `src/main/resources/db/migration/`：Flyway 迁移，不修改已应用迁移。

完整接口见 [认证与权限 API](../docs/api/identity-and-access.md)，数据模型、边界和 审查顺序见 [设计说明](../docs/architecture/identity-and-access.md)。

参数长度、分页默认值与上下限、角色和权限数量上限统一在 `common/ValidationLimits.java` 中维护，
请求校验注解与管理员初始化校验均引用这些编译期常量。普通用户的 `username` 使用邮箱，
最大长度与邮箱一致；管理员登录名使用独立的长度与格式限制。登录密码仅校验最大长度，
最小长度用于新建账号、修改/重置密码和管理员初始化。调整字段长度时需要核对数据库列容量，
必要时新增 Flyway 迁移，不修改已应用的迁移文件。

当前不包含邮箱验证、密码找回、第三方登录、自定义角色创建或应用内限流。公网发布前应配置网关限流和加密数据库连接。
组件版本仍由 `gradle.properties` 管理，产品组合见根目录 `release.json`。
