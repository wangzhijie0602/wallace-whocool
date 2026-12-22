# Docker Compose 部署

在仓库根目录执行本文命令。服务器需要 Docker Engine 20.10+、Docker Compose 2.20+，并能访问 `ghcr.io` 拉取镜像。

默认 Compose 运行 Java 21 后端和 Node.js 前端，连接已有的 MySQL 8.4。Nginx 仍由宿主机提供。需要本机空库时可使用下方开发配置。

前端默认在宿主机发布 `127.0.0.1:3000`，并将 `/api/` 去掉前缀后代理到 Compose 网络内的 `backend:8080`。通过同一个前端端口即可访问页面和 API。前端同时处理 Vue 历史路由回退、资源缓存、Cookie/CSRF 转发和健康检查。

## 首次启动

```sh
cp .env.example .env
chmod 600 .env
# 编辑 .env，填写数据库连接信息、快代理提取链接和满意堡加密密钥。
# 使用私有镜像时，先用具有 read:packages 权限的凭据登录 GHCR。
docker compose config --quiet
docker compose up -d --pull always --wait --wait-timeout 180
docker compose ps
curl --fail http://127.0.0.1:3000/api/actuator/health
```

数据库需提前创建。启动前必须提供 `DATABASE_URL`、`DATABASE_USERNAME`、`DATABASE_PASSWORD`、`MANYIBAO_PROXY_API_URL` 和 `MANYIBAO_ENCRYPTION_KEY`。后端发现数据库中没有超级管理员时，优先使用 `admin`，占用时改用 `admin-1`、`admin-2` 等空闲用户名。用 `docker compose logs backend` 查看新建账号的实际用户名和随机密码。正常启动沿用已有的超级管理员凭据。

启动时 Flyway 自动执行未应用的迁移。`frontend` 等待 `backend` 健康后启动。`/healthz` 检查前端服务，`/api/actuator/health` 同时经过前端代理并检查后端与数据库。

满意堡远端查询经账号固定代理访问。请在 `.env` 设置 `MANYIBAO_PROXY_API_URL` 为快代理 getdps 的完整私有 HTTPS 链接（`num=1&format=json&f_auth=1&f_loc=1`）；实际密钥不要提交。MySQL V1 创建持久绑定及加密认证字段，首次查询提取，后续及重启后复用，故障时才更换；旧来源绑定在使用前替换。代理自身允许 Basic 认证，满意堡业务始终保持严格 HTTPS；接口无结果或代理连接失败时查询报错，不回退直连。后端需允许访问 `dps.kdlapi.com:443` 及返回的公网代理端口，详见 [账号固定代理与 HTTPS 边界](manyibao-proxy.md)。

## 恢复超级管理员

忘记密码时，在有权访问部署主机的终端执行以下命令。后端恢复期间会短暂停服。

```sh
docker compose stop backend
docker compose run --rm --no-deps backend --reset-super-admin-password
# 记录终端输出的用户名和新密码，按 Ctrl+C 停止临时容器。
docker compose up -d --wait backend
```

此次操作保留原账号及业务关联，并撤销旧会话。登录后可在个人主页修改密码。请限制对包含随机密码的启动输出和容器日志的访问。

## 外部 MySQL 8.4

```dotenv
DATABASE_URL=jdbc:mysql://host.docker.internal:3306/wallace-whocool-dev
DATABASE_USERNAME=wallace_dev
DATABASE_PASSWORD='replace-with-your-database-password'
```

Compose 已配置 `host.docker.internal:host-gateway`。容器内的 `localhost` 指向容器自身。宿主机 MySQL 应允许来自实际 Docker 网段的连接，仅向所需网段开放端口。远程开发库使用对应主机名。应用账号仅需目标库的迁移和业务权限，包括表、索引、外键、视图及 Flyway 历史表。连接默认要求 TLS，统一使用 UTC 和 READ COMMITTED。需要校验证书和主机名时，在可信证书配置完毕后使用 `sslMode=VERIFY_IDENTITY`。

**切换数据库前先备份并演练恢复。** 此版本仅打包 MySQL 驱动和 `db/mysql` 下的迁移。不要沿用 PostgreSQL JDBC 地址或复制旧库的 Flyway 历史表。空库启动不会复制账号、门店数据、台账和货物资料。导入、核对及回退演练完成前保留原库、旧镜像及其配置，不切换线上流量。

## 本地独立 MySQL 开发环境

从源码在独立工作目录运行。复制 `.env.example` 为 `.env.dev` 并限制读写权限，填写专用的普通账号 `DATABASE_USERNAME`、`DATABASE_PASSWORD`、独立的 `MYSQL_DEV_ROOT_PASSWORD`、测试加密密钥和代理配置。不要复制线上凭据。建议将 `IMAGE_TAG` 设为 `local-dev`，避免本地构建覆盖已有版本标签。开发配置固定使用 `mysql:3306/wallace-whocool-dev`，禁用外部模型，HTTP 会话默认不要求 HTTPS。

```sh
export COMPOSE_FILE=docker-compose.yml:docker-compose.mysql-dev.yml
docker compose --env-file .env.dev config --quiet
docker compose --env-file .env.dev up -d --build --wait --wait-timeout 240
curl --fail http://127.0.0.1:3000/api/actuator/health
docker compose --env-file .env.dev down
unset COMPOSE_FILE
```

MySQL 不发布宿主机端口。普通账号通过 TLS 健康检查后，后端才启动并执行 Flyway。数据保存在项目专属的 `mysql-dev-data` 卷中，常规 `down` 保留该卷。数据库初始化变量仅在首次建库时生效。CI 使用独立项目，清理时仅删除该次临时卷。

## 直接访问前端端口

默认只绑定回环地址，适合交给宿主机 Nginx 提供 HTTPS。需要直接访问服务器前端端口进行 HTTP 联调时，在 `.env` 设置：

```dotenv
FRONTEND_BIND_ADDRESS=0.0.0.0
SESSION_COOKIE_SECURE=false
```

重新创建容器后访问 `http://服务器IP:3000`。浏览器通过该端口请求页面和 `/api`。宿主机的 3000 端口被占用时，可设置 `FRONTEND_PORT` 选择其他端口。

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

## 日志

两端日志保存在项目的 `log` 目录，容器重建和删除后仍保留：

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

入口脚本会初始化挂载目录的权限，然后以 UID/GID `10001` 运行 Java 和 Node 服务。

两端默认使用 `info` 级别，按日期和约 20 MB 的单文件大小轮转，每端归档总量上限约为 1 GB。后端保留最近 14 天的归档，前端最多保留 14 份归档。`application.log.txt` 是前端轮转库的归档索引。Docker 控制台日志按每文件 10 MB、最多 3 份轮转。

前端服务的 JSON 日志记录启动、停止、代理错误和访问路径、状态码、耗时。成功请求为 `info`，4xx 为 `warn`，5xx 为 `error`。访问日志跳过健康检查，并省略请求体、查询参数、Cookie 和 CSRF 请求头。

```sh
tail -F log/backend/application.log log/frontend/application.log
docker compose logs --tail=100 backend frontend
```

修改 `.env` 后重新创建容器加载配置，无需重建镜像：

```sh
docker compose up -d --force-recreate --wait --wait-timeout 180
```

`docker compose restart` 不会重新加载 `.env`。宿主机 Nginx 自身的日志仍按服务器现有配置管理，不受项目 `.env` 影响。

## 密钥配置与迁移

满意堡密码使用 AES-GCM 加密。必须在 `.env` 或部署环境中设置 `MANYIBAO_ENCRYPTION_KEY`，值是 Base64 编码的 32 字节。全新部署可用 `openssl rand -base64 32` 生成。空值会被 Compose 拒绝，无效值会导致后端启动失败。

迁移已有数据库时须沿用原密钥。已使用环境变量的部署继续使用相同值。旧部署使用密钥文件时，把原文件中的 Base64 文本填入 `.env`。更换密钥会导致已有账号密码无法解密。

旧文件可从原宿主机的 `./data/manyibao-accounts.key` 取得。若放在旧命名卷里，可在旧后端容器仍存在时备份。自定义了 Compose 项目名的部署需替换命令中的容器名。

```sh
mkdir -p backup
chmod 700 backup
docker cp wallace-whocool-backend-1:/app/data/manyibao-accounts.key backup/manyibao-accounts.key
chmod 600 backup/manyibao-accounts.key
```

数据库备份时一并安全备份密钥和 `.env`。

## 更新与排查

部署已发布的新版本前，先备份数据库和密钥，再执行：

```sh
docker compose config --quiet
docker compose up -d --pull always --wait --wait-timeout 180
```

从旧版升级时，保存原 `.env` 和密钥，按新示例核对 MySQL 目标、满意堡和前端入口设置。原先自定义过 `COMPOSE_PROJECT_NAME` 的部署继续沿用原值，以更新现有 Compose 项目。原先配置过 `LOG_DIR` 的部署可在原路径查看历史日志，新的日志写入项目下的 `log/`。将原先直连宿主机后端端口的探活切换到前端的 `/api/actuator/health`。

回滚前核对数据库迁移兼容性，保留已经执行的 Flyway 迁移。

```sh
docker compose ps -a
docker compose logs --tail=200 backend frontend
# 停止并移除容器，保留宿主机的日志目录。
docker compose down
```

后端不健康时先检查数据库可达性、迁移错误和加密密钥；前端返回 502 时检查后端健康与日志。Docker 的 `unhealthy` 状态本身不会触发重启，`restart: unless-stopped` 在进程退出时生效。

## GHCR 镜像

`v1.0.1` 等产品版本标签推送后，GitHub Actions 会依次执行版本检查、前后端构建与测试、Docker 镜像构建，以及真实容器登录和文件日志检查。全部成功后才将本次验证的镜像推送到：

- `ghcr.io/wangzhijie0602/wallace-whocool-backend:1.0.1`
- `ghcr.io/wangzhijie0602/wallace-whocool-frontend:1.0.1`

镜像以产品版本为标签，OCI 元数据包含源码仓库地址及提交 SHA。工作流使用具有 `packages: write` 权限的内置 `GITHUB_TOKEN` 发布，无需把个人令牌写进项目，认证说明见 [GitHub Container registry 文档](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry)。首次发布的包默认是私有包，镜像可见性保持仓库管理员的配置。

Compose 默认拉取这两个 GHCR 镜像的 `latest` 标签。在 `.env` 中将 `IMAGE_TAG` 设置为具体版本可固定部署版本。私有镜像需先使用具有 `read:packages` 权限的凭据登录。

```sh
docker login ghcr.io --username wangzhijie0602
# 按提示输入只用于拉取的令牌，再执行：
docker compose up -d --pull always --wait --wait-timeout 180
```

PR 和普通手动运行用于构建验证。版本发布成功后会同步 `latest` 和 `main`，也可在 Actions 中手动执行标签同步。镜像发布不会修改服务器部署或自动创建 GitHub Release。

两个镜像统一以仓库根目录作为构建上下文，使用根目录 `.dockerignore` 文件白名单，仅复制源码、构建配置及运行脚本。实际 `.env`、`application-local.yml`、管理员凭据、日志、密钥和备份均不进入镜像或版本库。
