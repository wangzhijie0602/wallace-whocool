# 后端

Wallace WhoCool 后端使用 Java 21、Spring Boot 4.1.2、Gradle 9.9.4、MyBatis-Plus 和 MySQL 8.4。
已实现账号密码登录、数据库持久化会话和角色权限管理。公开注册已关闭，旧 `/auth/register` 地址及其子路径在安全配置中对所有身份禁止访问，且不再包含注册创建逻辑。

已支持个人资料/密码维护、单用户授权、管理员创建/重置密码/封禁/删除用户，以及固定内置超级管理员，见 [用户模块说明](../docs/development/user-module.md)。

从 3.0.0 起使用 MySQL 8.4。空库启动只初始化结构、授权和管理员，商品、物料、配方和门店业务资料需单独维护。现有 MySQL V1–V13 是已发布基线，后续变更只新增版本脚本。

## MySQL 本地启动

需要 JDK 21 和支持 TLS 的 MySQL 8.4。提前创建空库 `wallace-whocool-dev`，仅授予应用账号该库的迁移和读写权限。首次构建需联网下载 Gradle 和依赖。
默认在 `backend/` 目录启动，配置文件也从该目录读取。

1. 可通过环境变量启动。需要本地配置时，将 `application-local.example.yml` 复制为 `application-local.yml`。
2. 填写数据库地址、账号和密码，或通过环境变量注入。配置快代理提取地址和 `MANYIBAO_ENCRYPTION_KEY`，使用已有数据库时须沿用原密钥。
3. 在 `backend/` 执行：

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
.\gradlew.bat bootRun
```

macOS / Linux：

```sh
bash ./gradlew bootRun
```

默认后端地址为 `http://localhost:8080`，公开健康检查为 `/actuator/health`。
首次启动会由 Flyway 建表、初始化角色和权限；已完成的迁移不会重复执行。
启动现在依赖数据库，数据源不可用或迁移失败时启动失败，不会切换到内存模拟数据。

`application-local.yml` 被 Git 忽略。旧配置若声明了 `spring.datasource`，需更新或移除该段以免覆盖默认值，保留原加密密钥和代理配置。Flyway 仅扫描 `classpath:db/mysql`，不会把 其他数据库的历史数据或物料工作簿导入新库。

## 超级管理员初始化与恢复

后端每次启动都按 `SUPER_ADMIN` 角色检查账号。没有超级管理员时，优先创建 `admin`。若已被占用，依次尝试 `admin-1`、`admin-2` 等空闲用户名。已有普通账号及其权限会保留。新密码由后端随机生成，无需配置环境变量。实际用户名和密码在事务提交后一次性输出到启动控制台。Docker 部署可通过 `docker compose logs backend` 查看。

密码长度为 12–128 字符。具备 `users:manage` 的账号管理员可创建普通账号，并查看和维护当前归自己管理的普通账号。新账号默认归创建人，超级管理员可调整普通账号归属。所有账号使用用户名登录。账号管理员只能分配超级管理员指定的角色。
正常启动沿用已有启用的超级管理员账号及密码，包括已改名的账号。如果从异常数据中发现超级管理员已停用，启动时会重新启用并轮换密码。

忘记密码时，先停止原后端。在 `backend/` 目录前台启动一次，并在控制台查看当前用户名和新密码。

```powershell
.\gradlew.bat bootRun --args="--reset-super-admin-password"
```

```sh
./gradlew bootRun --args='--reset-super-admin-password'
```

重置会保留原账号及业务关联，并撤销其旧会话。取得凭据后，停止该进程，并按正常命令启动。请勿把此参数放入常驻启动配置，每次携带该参数启动都会轮换密码。登录后可在个人主页修改密码。请限制对启动输出的访问。Docker 恢复步骤见 [Docker Compose 部署](../docs/development/deployment.md#恢复超级管理员)。

## 环境配置

| 配置 | 说明 |
| --- | --- |
| `DATABASE_URL` | 默认 `jdbc:mysql://127.0.0.1:3306/wallace-whocool-dev`，外部 Compose 部署须显式提供 |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | 必填，数据库账号和密码 |
| `SPRING_PROFILES_ACTIVE` | 默认 dev，生产使用 prod |
| `SERVER_PORT` | 默认 8080 |
| `SESSION_COOKIE_SECURE` | 开发默认 false；prod 默认 true，可设为 false 用于 HTTP 联调 |
| `MANYIBAO_ENCRYPTION_KEY` | 必填，满意堡密码加密密钥，Base64 编码的 32 字节 |
| `MANYIBAO_PROXY_API_URL` | 必填，快代理 getdps 的完整私有 HTTPS 链接，要求 `num=1&format=json&f_auth=1&f_loc=1`；每账号持久绑定，仅故障时更换 |
| `BACKEND_LOG_LEVEL` / `BACKEND_ROOT_LOG_LEVEL` | 业务/框架日志级别，默认 info，支持 debug、warn、error 等 |
| `BACKEND_LOG_DIR` | 默认 `./log/backend`，保存 `application.log` 和 `archive/` 下的压缩归档 |
| `BACKEND_LOG_MAX_FILE_SIZE` / `BACKEND_LOG_MAX_HISTORY` / `BACKEND_LOG_TOTAL_SIZE_CAP` | 后端轮转大小、保留天数、归档总量，默认 20MB / 14 / 1GB |

Hikari 使用 READ COMMITTED。Connector/J 要求 TLS，按 UTC 设置每个连接的时区，并将会话级 `group_concat_max_len` 设置为 16777216。不要在 JDBC 地址中覆盖这些配置。
生产通过同源 HTTPS 反向代理访问。浏览器 `/api/` 代理至后端并去掉前缀，保留 Cookie 和 CSRF 请求头。

发往满意堡的 HTTPS 请求统一使用按账号持久绑定的快代理 CONNECT 出口，移动端与销售 BI 共用该账号的代理。代理自身 Basic 认证仅发给代理，认证加密保存；提取接口不发送满意堡凭据。故障时重建登录会话，最多尝试三次，不关闭证书或域名校验；详见 [账号固定代理](../docs/development/manyibao-proxy.md)。

Docker 镜像使用 Java 21 多阶段构建，运行时以普通用户启动 JVM。Compose 提供健康检查和日志目录挂载，并通过环境变量传入密钥。完整步骤见 [服务器部署](../docs/development/deployment.md)。

## 测试和构建

在 `backend/` 运行 `bash gradlew clean build` 可构建 JAR 并执行离线单元测试。使用 `bash gradlew integrationTestClasses` 单独检查集成测试编译。

### MySQL 隔离集成测试

CI 为每次检查创建独立的 MySQL 8.4 服务。手动运行时，请先准备支持 TLS 的本机临时库 `wallace-whocool-dev`，端口 3306，注入 `MYSQL_DEV_HOST=127.0.0.1`、`MYSQL_DEV_USER` 和 `MYSQL_DEV_PASSWORD`。测试账号只授予该空库的建表、视图、迁移及读写权限。禁止使用生产库或共享业务库。

```bash
# 在项目根目录安装浏览器依赖，确保本机有 Chrome、JDK 21、Node.js 24 和 pnpm。
pnpm --dir frontend install --frozen-lockfile
cd backend
PLAYWRIGHT_CHANNEL=chrome bash gradlew databaseCheck integrationTest browserTest
python3 ../scripts/check-mysql-tests.py --database --browser
```

- `databaseCheck` 对独立库执行 Flyway，重复迁移时验证没有新脚本。随后验证业务事务、库存并发、任务租约、AI 配额和 HTTP 会话。检查会在实际测试表中写入和清理临时样本，请勿与其他进程共用该库。
- `integrationTest` 运行应用和升级测试。升级测试在 MySQL V2 装入合成数据，验证后续迁移保留数据和约束。
- `browserTest` 使用两个视口分别启动应用，连接各自的隔离表集。
- 后两项使用随机 `it_<16位十六进制>_` 前缀，结束后按逆序清理。异常中断后仅按本次日志中的完整前缀核对残留，禁止按通用前缀批量删除。

两个视口分别启动 Spring 应用和新表集，使用独立浏览器上下文登录。Vite 仅监听 `127.0.0.1:15174`，代理至本轮 Spring 随机端口。请保持该端口空闲。浏览器不拦截业务接口。满意堡网关提供合成单据，模型密钥留空，分析通过真实事件流验证本地统计。测试中不需要填写真实门店账号或模型密钥。

Gradle 报告位于 `build/reports/tests/browserTest/index.html`。浏览器失败上下文按视口保存至 `frontend/test-results/mysql/`。可选用 `BROWSER_SCREENSHOTS=1` 留存页面截图。CI 在 MySQL 服务中执行此任务，原有前端模拟接口测试仍独立运行。

用 `tasks` 查看可用任务。`bootRun --args` 将参数传给 Spring Boot，`test --tests` 可运行指定测试。

```powershell
.\gradlew.bat bootRun --args="--server.port=8081"
.\gradlew.bat test --tests '*UserModulePolicyTests'
.\gradlew.bat tasks
```

停止服务使用 Ctrl+C；也可直接运行构建生成的可执行 JAR。

## 代码与接口

- `controller/`：JSON API 和方法权限声明。
- `service/` 负责业务逻辑和事务边界。
- `mapper/` 定义 MyBatis 接口和固定 SQL 注解。
- `src/main/resources/mapper/` 存放复杂查询、动态 SQL 与批量写入的 XML 映射。
- `entity/`、`dto/`、`vo/`：内部数据、入参、对外响应。
- `security/`、`config/`：会话身份、实时权限、框架配置和管理员引导。
- `common/`：公共参数限制、账号规范化与统一异常响应。
- `src/main/resources/db/mysql/`：Flyway 迁移，不修改已应用迁移。

完整接口见 [认证与权限 API](../docs/api/identity-and-access.md)，数据模型、边界和 审查顺序见 [设计说明](../docs/architecture/identity-and-access.md)。

参数长度、分页默认值与上下限、角色和权限数量上限统一在 `common/ValidationLimits.java` 中维护，
请求校验注解引用这些编译期常量。用户名最长 254 字符。登录密码仅校验最大长度，
最小长度用于新建账号、修改和重置密码。调整字段长度时需要核对数据库列容量，
必要时新增 Flyway 迁移，不修改已应用的迁移文件。

当前不包含密码找回、第三方登录或应用内限流。公网发布前应配置网关限流和加密数据库连接。
后端构建版本直接读取根目录 `VERSION`，与前端及整个项目统一；无需单独维护版本配置。
