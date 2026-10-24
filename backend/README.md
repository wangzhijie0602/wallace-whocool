# Backend

Wallace WhoCool 后端基础工程：Java 21、Spring Boot 4.1.2、Gradle 9.8.2。

已初始化 Spring MVC、Jakarta Validation、Actuator 与 JUnit 测试，提供可启动、可构建的基础服务。
数据库尚未选定，目前不依赖数据库即可启动；MyBatis-Plus 与 MySQL / PostgreSQL 在下一步接入。

## 环境要求

- JDK 21，`JAVA_HOME` 指向 JDK 安装目录。
- 首次构建需要联网下载 Gradle 和依赖。
- 使用仓库中的 Gradle Wrapper，无需单独安装 Gradle。

Windows PowerShell 示例（替换为实际 JDK 路径）：

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
cd backend
.\gradlew.bat clean build
.\gradlew.bat bootRun
```

macOS / Linux：

```sh
cd backend
bash ./gradlew clean build
bash ./gradlew bootRun
```

默认端口为 `8080`，健康检查：

```http
GET http://localhost:8080/actuator/health
```

预期返回 HTTP 200，响应 JSON 中的 `status` 为 `UP`，并可能包含探针分组信息。当前仅开放 health 管理端点及其子路径。

## Windows 快捷脚本

在 `backend/` 目录运行，也可以从任意目录通过脚本完整路径调用：

```powershell
.\start.bat
.\test.bat
```

`start.bat` 通过 Gradle Wrapper 启动服务，停止服务使用 Ctrl+C。
`test.bat` 运行测试；测试报告位于 `build/reports/tests/test/index.html`。
两个脚本都会传递额外的 Gradle 参数并保留退出码，例如：

```powershell
.\start.bat --args="--server.port=8081"
.\test.bat --rerun-tasks
```

## 构建与运行

```powershell
# 测试并生成可执行 JAR
.\gradlew.bat clean build

# 直接运行打包产物
& "$env:JAVA_HOME\bin\java.exe" -jar build\libs\wallace-whocool-backend-0.1.0-alpha.1.jar

# 以生产环境启动（可按需更改端口）
$env:SPRING_PROFILES_ACTIVE = 'prod'
$env:SERVER_PORT = '8081'
.\gradlew.bat bootRun
```

以上构建与运行命令均在 `backend/` 内执行。停止服务使用 Ctrl+C。
测试会随机分配端口并实际请求健康检查接口，不需要数据库。

## 配置约定

| 配置 | 用途 |
| --- | --- |
| `application.yml` | 公共配置，默认使用 `dev` 环境 |
| `application-dev.yml` | 开发环境配置 |
| `application-prod.yml` | 生产环境配置 |
| `SPRING_PROFILES_ACTIVE` | 切换环境，默认为 `dev` |
| `SERVER_PORT` | HTTP 监听端口，默认为 `8080` |

数据库密码等敏感值通过环境变量或部署配置注入，不提交到仓库。

## 代码目录

基础包为 `com.wallace.whocool`，启动类为 `WallaceWhocoolApplication`。

- `common/`：通用响应、异常与工具。
- `config/`：框架与组件配置。
- `controller/`：RESTful API 控制器。
- `service/`、`service/impl/`：业务接口及实现。
- `mapper/`：后续 MyBatis-Plus Mapper 接口。
- `entity/`、`dto/`、`vo/`：数据库实体、传输对象与响应对象。
- `src/main/resources/mapper/`：后续 MyBatis XML 映射。
- `src/test/java/com/wallace/whocool/`：测试。

Gradle Wrapper 与其 JAR、分发包校验值纳入版本管理；依赖缓存和构建产物不纳入版本管理。

## 组件版本

后端版本由 `gradle.properties` 中的 `version` 管理，构建产物随该版本命名。
发布时同步根目录 `release.json`，详见 [版本管理](../docs/development/versioning.md)。

## 版本依据

- [Spring Boot 官方系统要求](https://docs.spring.io/spring-boot/system-requirements.html)
- [Spring Initializr](https://start.spring.io/)
