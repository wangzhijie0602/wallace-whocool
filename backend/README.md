# Backend

Java 21 + Spring Boot + Gradle + MyBatis-Plus 后端服务。

当前仅建立目录与环境配置骨架，尚未添加 Gradle 构建文件、启动类或业务代码，暂不能直接启动。

## 目录约定

Java 基础包暂定为 `com.wallace.whocool`。

- `src/main/java/com/wallace/whocool/common/`：通用响应、异常与公共工具。
- `config/`：框架与组件配置。
- `controller/`：RESTful API 控制器。
- `service/`：业务接口，`service/impl/` 存放实现。
- `mapper/`：MyBatis-Plus Mapper 接口。
- `entity/`：数据库实体。
- `dto/`：请求与业务传输对象。
- `vo/`：接口响应对象。
- `src/main/resources/mapper/`：MyBatis XML 映射文件。
- `src/test/java/com/wallace/whocool/`：后端测试。

## 环境配置

- `application.yml`：公共配置，默认使用 `dev` 环境。
- `application-dev.yml`：开发环境配置占位。
- `application-prod.yml`：生产环境配置占位。
- 使用 `SPRING_PROFILES_ACTIVE` 切换环境。
- 数据库待在 MySQL / PostgreSQL 中选定，再补充依赖与连接配置。
- 密码等敏感信息通过环境变量注入，不写入受版本管理的配置文件。
