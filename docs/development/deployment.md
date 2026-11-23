# Docker Compose 部署

在仓库根目录执行本文命令。服务器需要 Docker Engine 20.10+、Docker Compose 2.20+ 和 BuildKit。镜像构建需要访问基础镜像仓库、Gradle/Maven 和 npm 仓库；服务器不需要安装 Java、Node.js 或 pnpm。

Compose 只运行两个服务：`backend` 是 Java 21 / Spring Boot，`frontend` 是 Node.js 生产静态服务。**不会创建 Nginx 或 PostgreSQL 容器**，这两项沿用宿主机已有服务。

前端默认监听宿主机 `127.0.0.1:3000`，后端监听 `127.0.0.1:8080`。前端除了提供 Vue 构建产物，还会将 `/api/` 去掉前缀后代理到 `backend:8080`，所以只访问前端端口即可使用完整应用。Vue 历史路由回退、资源缓存、Cookie/CSRF 转发和健康检查均由前端生产服务处理，无需运行 Vite dev/preview。

## 首次启动

```sh
cp .env.example .env
chmod 600 .env
# 编辑 .env，填写数据库连接信息。
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 180
docker compose ps
curl --fail http://127.0.0.1:3000/api/actuator/health
```

数据库需提前创建，并在 `.env` 中填写数据库连接信息。后端发现数据库中没有超级管理员时，优先使用 `admin`，占用时改用 `admin-1`、`admin-2` 等空闲用户名。用 `docker compose logs backend` 查看新建账号的实际用户名和随机密码。正常启动沿用已有的超级管理员凭据。

启动时 Flyway 自动执行未应用的迁移。`frontend` 等待 `backend` 健康后启动。`/healthz` 检查前端服务，`/api/actuator/health` 同时经过前端代理并检查后端与数据库。

满意堡远端查询经账号固定代理访问。请在 `.env` 设置 `MANYIBAO_PROXY_API_URL` 为快代理 getdps 的完整私有 HTTPS 链接（`num=1&format=json&f_auth=1&f_loc=1`）；实际密钥不要提交。V34/V35 自动创建持久绑定及加密认证字段，首次查询提取，后续及重启后复用，故障时才更换；旧来源绑定在使用前替换。代理自身允许 Basic 认证，满意堡业务始终保持严格 HTTPS；接口无结果或代理连接失败时查询报错，不回退直连。后端需允许访问 `dps.kdlapi.com:443` 及返回的公网代理端口，详见 [账号固定代理与 HTTPS 边界](manyibao-proxy.md)。

## 恢复超级管理员

忘记密码时，在有权访问部署主机的终端执行以下命令。后端恢复期间会短暂停服。

```sh
docker compose stop backend
docker compose run --rm --no-deps backend --reset-super-admin-password
# 记录终端输出的用户名和新密码，按 Ctrl+C 停止临时容器。
docker compose up -d --wait backend
```

此次操作保留原账号及业务关联，并撤销旧会话。登录后可在个人主页修改密码。请限制对包含随机密码的启动输出和容器日志的访问。

## 宿主机 PostgreSQL

```dotenv
DATABASE_URL=jdbc:postgresql://host.docker.internal:5432/wallace-whocool
DATABASE_USERNAME=wallace-whocool
DATABASE_PASSWORD='replace-with-your-database-password'
```

Compose 已添加 `host.docker.internal:host-gateway`，容器通过它连接宿主机；容器中的 `localhost` 指向容器自身。填写已有数据库的实际名称、账号和密码，JDBC URL 可附加所需 SSL 参数。数据库账号需具备业务表及 Flyway 迁移所需权限。

宿主机 PostgreSQL 必须监听 Docker 可以访问的地址，并在 `pg_hba.conf` 和防火墙中允许实际 Docker 网段。如果只监听 `127.0.0.1`，通过网关连接会失败。使用 `docker network inspect <项目名>_default` 查看实际网段，仅对所需网段放行，不需要将 5432 暴露到公网。映射方式见 [Docker Compose 网络文档](https://docs.docker.com/compose/how-tos/networking/)。

## 直接访问前端端口

默认只绑定回环地址，适合交给宿主机 Nginx 提供 HTTPS。需要直接访问服务器前端端口进行 HTTP 联调时，在 `.env` 设置：

```dotenv
FRONTEND_BIND_ADDRESS=0.0.0.0
FRONTEND_PORT=3000
SESSION_COOKIE_SECURE=false
```

重新创建容器后访问 `http://服务器IP:3000`。浏览器通过该端口请求页面和 `/api`，无需额外配置后端域名或跨域。`FRONTEND_PORT`、`BACKEND_PORT` 仅修改宿主机发布端口；容器内端口固定为 3000 和 8080，代理及健康检查始终保持一致。

`SESSION_COOKIE_SECURE` 默认 true，必须通过 HTTPS 才能保持登录；HTTP 联调设为 false，正式使用 HTTPS 后恢复 true。

## 宿主机 Nginx

将 [Nginx 配置示例](../../deploy/nginx.conf.example) 合并到宿主机已有站点的 `server` 中。HTTPS 监听、域名及证书沿用现有配置；默认将完整路径转发至 `http://127.0.0.1:3000`。

```nginx
location / {
    proxy_pass http://127.0.0.1:3000;
    proxy_set_header Host $http_host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    client_max_body_size 11m;
    proxy_read_timeout 300s;
    proxy_send_timeout 300s;
}
```

这里保留完整 `/api` 路径，由前端 Node 服务去掉前缀后转发。宿主机 Nginx 应覆盖 `X-Forwarded-Proto`，后端 prod profile 识别转发协议。若调整 `FRONTEND_PORT`，同步修改宿主机代理地址。检查 `nginx -t` 成功后再按服务器现有方式重载 Nginx。

## 日志与级别

默认将两端日志绑定至项目的 `log` 目录，容器重建和删除后仍保留：

```text
log/
├── backend/
│   ├── application.log
│   └── archive/application.YYYY-MM-DD.N.log.gz
└── frontend/
    ├── application.log
    ├── *.log.gz
    └── application.log.txt
```

`LOG_DIR` 支持相对或绝对路径。两个入口脚本会初始化挂载目录的权限，然后以 UID/GID `10001` 运行 Java/Node 服务，无需手动执行 `chmod 777`。

| 环境变量 | 默认值 | 作用 |
| --- | --- | --- |
| `BACKEND_LOG_LEVEL` | `info` | 后端业务日志阈值 |
| `BACKEND_ROOT_LOG_LEVEL` | `info` | Spring、数据库驱动等框架日志阈值 |
| `BACKEND_LOG_MAX_FILE_SIZE` | `20MB` | 后端单文件轮转大小 |
| `BACKEND_LOG_MAX_HISTORY` | `14` | 后端归档保留天数 |
| `BACKEND_LOG_TOTAL_SIZE_CAP` | `1GB` | 后端归档总量上限 |
| `FRONTEND_LOG_LEVEL` | `info` | 前端 Node 服务日志阈值 |
| `FRONTEND_LOG_MAX_SIZE` | `20M` | 前端单文件轮转大小 |
| `FRONTEND_LOG_MAX_FILES` | `14` | 前端归档保留份数 |
| `FRONTEND_LOG_TOTAL_SIZE_CAP` | `1G` | 前端归档总量上限 |

后端支持 `trace/debug/info/warn/error/off`，前端额外支持 `fatal`，均不区分大小写。例如 `BACKEND_LOG_LEVEL=debug`、`BACKEND_ROOT_LOG_LEVEL=info` 仅增加业务调试日志；两项均设为 warn 时只记录后端警告及错误。

前端日志使用 JSON，记录服务启动/停止、代理错误和访问路径、状态码、耗时。成功请求为 info、4xx 为 warn、5xx 为 error，设置 `FRONTEND_LOG_LEVEL=warn` 就不再记录成功请求；debug 会增加服务配置事件。健康检查不写访问日志，也不会记录请求体、查询参数、Cookie 或 CSRF 请求头。这里的前端日志来自服务器，浏览器的 console、Vue/JavaScript 异常不会自动上传。

后端由 Spring Boot Logback 按日期和大小轮转，详见 [Spring Boot 日志文档](https://docs.spring.io/spring-boot/reference/features/logging.html)。前端按大小及每天轮转，压缩归档，并按保留份数与总量清理；`application.log.txt` 是轮转库管理归档的历史索引，不要手动编辑。归档上限不包含当前活动文件。两端日志同时输出控制台，Docker 控制台日志按每文件 10MB、保留 3 份限制。

```sh
tail -F log/backend/application.log log/frontend/application.log
docker compose logs --tail=100 backend frontend
```

修改 `.env` 后重新创建容器加载配置，无需重建镜像：

```sh
docker compose up -d --force-recreate --wait --wait-timeout 180
```

`docker compose restart` 不会重新加载 `.env`。宿主机 Nginx 自身的日志仍按服务器现有配置管理，不受项目 `.env` 影响。

## 密钥持久化与备份

满意堡密码使用 AES-GCM 加密。`MANYIBAO_ENCRYPTION_KEY` 留空时，自动生成密钥并保存到 `backend-data` 命名卷中的 `/app/data/manyibao-accounts.key`，容器重建后复用。显式配置需为 Base64 编码的 32 字节，可用 `openssl rand -base64 32` 生成。

迁移已有数据库时必须沿用原密钥：将原 `backend/manyibao-accounts.key` 的内容填入 `.env` 的 `MANYIBAO_ENCRYPTION_KEY`，或者将原文件恢复到命名卷同一路径；更换密钥会导致已有账号密码无法解密。

备份数据库时一并安全备份 `.env` 及使用中的密钥。使用自动生成的密钥时，可在运行中导出：

```sh
mkdir -p backup
chmod 700 backup
docker compose cp backend:/app/data/manyibao-accounts.key backup/manyibao-accounts.key
chmod 600 backup/manyibao-accounts.key
```

`docker compose down` 保留命名卷，`docker compose down -v` 会删除自动生成的密钥。已有数据环境不要用 `-v` 清理，保持 `COMPOSE_PROJECT_NAME` 稳定以继续使用原卷。

## 更新与排查

更新代码后，先备份数据库和密钥，再执行：

```sh
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 180
```

`IMAGE_TAG` 可设为产品版本或提交编号，区分本机构建镜像；部署仍应对应经过验证的仓库提交。回滚前核对数据库迁移兼容性，不修改已经执行的 Flyway 迁移。

```sh
docker compose ps -a
docker compose logs --tail=200 backend frontend
# 停止并移除容器，保留日志和密钥卷。
docker compose down
```

后端不健康时先检查数据库可达性、迁移错误和加密密钥；前端返回 502 时检查后端健康与日志。Docker 的 `unhealthy` 状态本身不会触发重启，`restart: unless-stopped` 在进程退出时生效。

## GHCR 镜像

`v1.0.1` 等产品版本标签推送后，GitHub Actions 会依次执行版本检查、前后端构建与测试、Docker 镜像构建，以及真实容器登录和文件日志检查。全部成功后才将本次验证的镜像推送到：

- `ghcr.io/wangzhijie0602/wallace-whocool-backend:1.0.1`
- `ghcr.io/wangzhijie0602/wallace-whocool-frontend:1.0.1`

镜像以产品版本为标签，OCI 元数据包含源码仓库地址及提交 SHA。工作流使用具有 `packages: write` 权限的内置 `GITHUB_TOKEN` 发布，无需把个人令牌写进项目，认证说明见 [GitHub Container registry 文档](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry)。首次发布的包默认是私有包，镜像可见性保持仓库管理员的配置。

服务器可保留 `.env.example` 的 `BACKEND_IMAGE` 与 `FRONTEND_IMAGE`，将 `IMAGE_TAG` 设置为根目录 `VERSION` 中的版本或所需历史版本，再直接拉取镜像，不在服务器编译。示例中的 `local` 仅用于本机构建。私有镜像需先使用具有 `read:packages` 权限的凭据登录：

```sh
docker login ghcr.io --username wangzhijie0602
# 按提示输入只用于拉取的令牌，再执行：
docker compose pull
docker compose up -d --no-build --wait --wait-timeout 180
```

分支、PR 和手动触发的检查只构建、验证，不发布镜像。镜像发布不会替你修改服务器部署或自动创建 GitHub Release。

两个镜像统一以仓库根目录作为构建上下文，使用根目录 `.dockerignore` 文件白名单，仅复制源码、构建配置及运行脚本。实际 `.env`、`application-local.yml`、管理员凭据、日志、密钥和备份均不进入镜像或版本库。
