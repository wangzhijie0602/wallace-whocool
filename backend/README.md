# 后端

Wallace WhoCool 后端使用 Java 21、Spring Boot 4.1.2、Gradle 9.9.4、MyBatis-Plus 和 MySQL 8.4。
已实现账号密码登录、数据库持久化会话和角色权限管理。公开注册已关闭，旧 `/auth/register` 地址及其子路径在安全配置中对所有身份禁止访问，且不再包含注册创建逻辑。

已支持个人资料/密码维护、单用户授权、管理员创建/重置密码/封禁/删除用户，以及固定内置超级管理员，见 [用户模块说明](../docs/development/user-module.md)。

盘点模块使用 JDK HttpClient 对满意堡执行只读查询，通过 V5 保存按业务账号隔离的盘点与网页台账，V6 增加台账自定义名称；使用 BigDecimal 计算，不依赖 Python。接口和边界见 [盘点模块](../docs/development/inventory.md)。

V7/V8 增加并导入共享货物资料，涵盖商品、物料、配方、配送规格和供应商台账；后续要货计算可使用数据库查询视图，见 [货物基础数据库](../docs/development/goods-catalog.md)。

## MySQL 8.4 开发联调

使用 JDK 21，在 `backend/` 目录运行专用 Gradle 任务。通过安全环境变量提供 `MYSQL_DEV_HOST`、`MYSQL_DEV_USER` 和 `MYSQL_DEV_PASSWORD`。两个任务均先核对 MySQL 版本及实际库名，端口固定为 3306，库名固定为 `wallace-whocool-dev`，强制 TLS。启动前仅加载 `db/mysql` 下的 Flyway 脚本。普通 `bootRun` 和部署包默认使用 MySQL，读取下述 `DATABASE_*`，与固定目标的开发任务区分。

- `./gradlew verifyMysqlHttpDev` 在随机回环端口启动应用，使用一次性加密密钥和合成账号，禁用管理员初始化、定时扫描、会话定时清理和外部模型。测试通过真实 HTTP 登录、查询、编辑和退出。结束时清理测试会话、用户、绑定及角色并关闭服务。进程若被强制终止，按日志中的随机名称核对残留。不要和其他持有授权写锁的验证任务并行运行。
- `./gradlew runMysqlDev` 在 `127.0.0.1:8080` 持续运行开发服务，端口可通过 `SERVER_PORT` 指定。还需提供该开发环境原有的 `MANYIBAO_ENCRYPTION_KEY` 和有效的 `MANYIBAO_PROXY_API_URL`。默认关闭模型解读。该入口保留管理员初始化和定时任务，会处理开发库中已有的任务。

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

`application-local.yml` 被 Git 忽略。旧配置若声明了 `spring.datasource`，需更新或移除该段以免覆盖默认值，保留原加密密钥和代理配置。Flyway 仅扫描 `classpath:db/mysql`，不会把 PostgreSQL 的历史数据或物料工作簿导入新库。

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

默认 `test` 任务的集成测试使用真实 PostgreSQL。指定 `TEST_DATABASE_URL` 后创建随机 `auth_it_…` schema，自动迁移并执行真实 HTTP 请求。
测试最后只删除它自己创建的 schema，不清理 public 下的业务数据。测试账号需要具有创建 schema 的权限。

```powershell
$env:TEST_DATABASE_URL = 'jdbc:postgresql://localhost:5432/wallace_test'
$env:TEST_DATABASE_USERNAME = 'wallace_test'
$env:TEST_DATABASE_PASSWORD = 'your-test-database-password'
.\gradlew.bat test
.\gradlew.bat clean build
```

未设置 `TEST_DATABASE_URL` 时，默认任务的 PostgreSQL 集成测试跳过，不能把跳过视为认证流程通过。
CI 启动独立 PostgreSQL 服务并设置这些变量，强制运行集成测试。

覆盖注册接口禁用且不写入账号、登录错误和会话轮换、CSRF、权限越权、已有会话上的授权撤销、封禁后的会话删除、超级管理员保护、管理员层级、自助资料与密码维护和参数校验。注册禁用验证携带有效 CSRF，覆盖匿名、普通用户、ADMIN 和 SUPER_ADMIN。最新验证状态见用户模块说明，不将未执行的数据库用例记为通过。
报告位于 `build/reports/tests/test/index.html`。构建输出位于 `build/libs/`。

### MySQL 隔离集成测试

GitHub Actions 的 `mysql-integration` 任务在推送到 `migration/mysql`、面向 `main` 的 PR、版本标签和手动构建时运行。仅同步已有镜像标签时跳过。每次使用运行器本机的临时 MySQL 8.4 服务，端口只绑定到 `127.0.0.1:3306`，测试账号只拥有 `wallace-whocool-dev` 的库级权限。无需配置远程数据库密钥。

任务通过 TLS 执行健康检查后，先用 `migrateMysqlDev` 从空库执行并校验 Flyway 脚本，再运行下列集成测试。`scripts/check-mysql-tests.py --browser` 检查应用、迁移和双端浏览器三组 JUnit 报告的最低用例数及跳过、失败和错误计数。测试结束后还会检查残留表和视图。MySQL 检查通过后才启动原构建任务，使用回环地址 `127.0.0.1:5432` 上的临时 PostgreSQL 服务验证历史兼容性，并通过独立的 MySQL 容器验证镜像部署。两者均使用各自的 `wallace-whocool-dev`。迁移分支推送只执行验证，不上传构建产物、不发布镜像、不更新滚动标签。

在安全环境中注入上文的 `MYSQL_DEV_HOST`、`MYSQL_DEV_USER`、`MYSQL_DEV_PASSWORD` 后执行 `./gradlew mysqlIntegrationTest`。此任务独立于 `test`，只接受 `wallace-whocool-dev` 和 MySQL 8.4。缺少凭据会报错。可用 `--tests '*MysqlApplicationTests'` 或 `--tests '*MysqlMigrationTests'` 分开运行。报告位于 `build/reports/tests/mysqlIntegrationTest/index.html`。

- 应用测试复用 99 项业务场景，启动随机回环端口并使用真实会话、事务与任务线程。每项重新初始化用户和业务样本。模型和上游使用测试替身。
- 16 项迁移测试验证 MySQL 合并基线。在 V2 写入合成样本，依次应用后续脚本，每项断言结束后回滚。PostgreSQL 独有的历史回填、触发器和工作簿导入仍由原库测试验证。
- 两个测试类分别在 dev 创建随机 `it_<16位十六进制>_` 前缀的独立表和视图。测试按版本读取 MySQL SQL 脚本并替换标识符，不使用已有业务表或 Flyway 历史。脚本执行器只支持当前简单 DDL 和种子语句，新增迁移语法时须同步核对隔离规则。Flyway 校验由 `migrateMysqlDev` 单独负责。
- 测试结束按创建顺序逆序清理。强制终止 JVM 可能留下对象，先用该次测试输出中的完整前缀核对归属，禁止按通用 `it_` 前缀批量删除。

### 桌面和移动端 MySQL 联调

`mysqlBrowserTest` 仅允许 `MYSQL_DEV_HOST=127.0.0.1`，复用上述固定 dev 库及随机前缀隔离机制。先在本机准备带 TLS 的 MySQL 8.4，注入开发账号和密码，安装 JDK 21、Node.js 24、pnpm 和 Chrome。从仓库根目录运行以下命令。

```bash
pnpm --dir frontend install --frozen-lockfile
cd backend
MYSQL_DEV_HOST=127.0.0.1 PLAYWRIGHT_CHANNEL=chrome ./gradlew mysqlBrowserTest
```

两个视口分别启动 Spring 应用和新表集，使用独立浏览器上下文登录。Vite 仅监听 `127.0.0.1:15174`，代理至本轮 Spring 随机端口。请保持该端口空闲。浏览器不拦截业务接口。满意堡网关提供合成单据，模型密钥留空，分析通过真实事件流验证本地统计。测试中不需要填写真实门店账号或模型密钥。

Gradle 报告位于 `build/reports/tests/mysqlBrowserTest/index.html`。浏览器失败上下文按视口保存至 `frontend/test-results/mysql/`。可选用 `BROWSER_SCREENSHOTS=1` 留存页面截图。CI 在 MySQL 服务中执行此任务，原有前端模拟接口测试仍独立运行。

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
- `src/main/resources/db/migration/`：Flyway 迁移，不修改已应用迁移。

完整接口见 [认证与权限 API](../docs/api/identity-and-access.md)，数据模型、边界和 审查顺序见 [设计说明](../docs/architecture/identity-and-access.md)。

参数长度、分页默认值与上下限、角色和权限数量上限统一在 `common/ValidationLimits.java` 中维护，
请求校验注解引用这些编译期常量。用户名最长 254 字符。登录密码仅校验最大长度，
最小长度用于新建账号、修改和重置密码。调整字段长度时需要核对数据库列容量，
必要时新增 Flyway 迁移，不修改已应用的迁移文件。

当前不包含密码找回、第三方登录或应用内限流。公网发布前应配置网关限流和加密数据库连接。
后端构建版本直接读取根目录 `VERSION`，与前端及整个项目统一；无需单独维护版本配置。
