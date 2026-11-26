# 满意堡账号固定代理

满意堡的登录、用户验证、盘点、要货、报废和销售 BI 请求统一经账号自己的 HTTP CONNECT 代理访问 HTTPS 目标。首次需要远端数据时从快代理提取一个代理；本地缓存命中不提取。同一账号地区下的可用代理持续复用，没有直连回退或跳过证书校验的开关。

## 快代理配置

启动前必须配置环境变量 `MANYIBAO_PROXY_API_URL`，也可在被 Git 忽略的 `backend/application-local.yml` 设置 `app.manyibao.proxy.api-url`。实际链接包含 API 密钥，不能写入版本库、镜像、日志或浏览器响应。

```dotenv
MANYIBAO_PROXY_API_URL='https://dps.kdlapi.com/api/getdps/?secret_id=YOUR_SECRET_ID&signature=YOUR_SIGNATURE&num=1&format=json&sep=1&f_auth=1&generateType=1&f_loc=1'
```

每次提取根据当前满意堡账号的地区设置生成`area`：选“河北省”传`area=河北省`，选“沧州市”传`area=沧州市`，保留完整名称，不去掉省、市后缀。配置链接已有`area`时覆盖，没有时追加，中文按UTF-8编码；其他查询参数的原始编码、顺序和值保持不变。地区来自共享离线省市数据，不向快代理发送账号名或密码。

Docker Compose 已转发此变量。没有配置时后端可启动，但远端查询会明确报错；不再提供其他服务商的默认接口。生产仅接受快代理官方 `https://dps.kdlapi.com/api/getdps/`，禁止跟随重定向。

提取请求始终 HTTPS 直连，只发送快代理自身的订单授权和筛选参数，不发送满意堡账号、密码、Token、Cookie、签名或业务请求正文。请求及完整响应限时 8 秒，正文上限 16 KiB。

[官方接口文档](https://www.kuaidaili.com/doc/api/getdps/)规定 `code=0` 表示成功，IP 列表位于 `data.proxy_list`。当前 `num=1&format=json&f_auth=1&f_loc=1` 的实际返回形式为：

```json
{
  "code": 0,
  "msg": "SUCCESS",
  "data": {
    "count": 1,
    "proxy_list": ["8.8.8.8:12345,PROXY_USER:PROXY_PASSWORD,河北"]
  }
}
```

后端严格检查成功码、数量和列表类型，提取公网 IPv4、端口及代理认证；快代理响应中的地区描述不另行持久化。无认证的标准 JSON `IP:端口` 条目也可用于白名单模式。拒绝内网、回环、链路本地、共享、文档及保留地址，以及非法端口或认证字段。不解析 HTML，不从任意文本扫描 IP，不保留旧接口的回退逻辑。接口返回的错误原文不直接暴露给浏览器或日志。

## 账号绑定和认证

- V34 创建 `manyibao_account_proxies`；V35 增加订单来源标记及加密认证字段。按满意堡账号记录绑定，重启、令牌过期、密码更新及连接缓存回收均不更换可用出口；删除账号时级联删除。
- 移动端和 BI 共用该账号的绑定。不同账号独立提取；上游如果返回相同端点，不能保证账号之间的 IP 不重复。
- 代理用户名密码使用现有 `ManyibaoPasswordCipher` 的 AES-GCM 加密后保存，认证密文绑定账号 ID、代理端点和订单来源。不能将其他账号或其他端点的密文直接复用。备份数据库时仍需一并备份原有加密密钥。
- 来源标记包含订单身份与账号地区的SHA-256摘要，不保存原始订单密钥。地区变化或读取到不含地区规则的旧绑定时，下一次业务连接前移除该账号旧绑定并按当前地区重新提取，不影响其他账号。更换订单或读取到没有来源标记的历史绑定时，先移除旧绑定，再从当前接口提取，不会继续连接旧来源的 IP。同一订单仅更新 API `signature` 时继续复用有效绑定。
- 并发首次分配保留先成功的绑定；失败移除同时匹配旧端点、来源和认证密文，避免删掉其他实例刚更新的绑定。

代理自身允许使用 HTTP Basic 认证，认证信息只出现在发给固定代理端点的 CONNECT 握手中。JDK 对 HTTP/1.1 和 HTTP/2 的源站请求均过滤 `Proxy-*` 头；本地真实 TLS 测试验证代理认证不会到达满意堡源站，源站的 `WWW-Authenticate` 也不会取得代理凭据。调用方不能自行传入 `Proxy-Authorization`。

应用主入口在任何 HTTP 客户端初始化前允许 CONNECT Basic，Gradle 测试 JVM 配置相同；这不关闭证书、域名或 TLS 协议检查。API 密钥、代理认证和满意堡认证相互独立。

## 故障与 HTTPS 边界

业务出口仅允许 `https://mobile.whocool.cn:443` 和 `https://hkbi2.whocool.cn:443`，禁止自动重定向。移动端强制 HTTP/2，BI 使用 HTTP/1.1；两者均只启用 TLS 1.2、TLS 1.3。

业务连接和提取接口都使用运行时随附的 `lib/security/cacerts` 验证证书，并显式检查 HTTPS 域名，不采纳 `javax.net.ssl.trustStore` 指定的额外信任库。不要向运行时 CA 库导入代理证书。MITM、证书不可信、证书域名错误均会拒绝，业务请求不降为 HTTP。

代理可以看到自身的 Basic 认证、服务器公网 IP、目标域名和端口、连接时间及流量大小。满意堡密码、Token、Cookie、具体路径、查询参数、请求正文和返回业务数据位于经过验证的 TLS 隧道内。

除账号地区或订单变化主动换绑外，仅连接失败、完整响应超时、TLS 校验失败或移动端无法协商 HTTP/2 才移除失效绑定；随后重新提取，清除该账号的 Token、BI Cookie 和 CSRF，重新登录并重做只读查询。一次操作最多尝试三次代理连接，连续失败即停止。满意堡源站的认证错误、权限错误、429、HTTP 服务器错误或响应超限不因代理机制更换 IP，原有认证刷新和限流策略继续生效。

移动端完整响应限时 15 秒，BI 完整响应限时 30 秒，超时取消请求。大小检查和完整正文超时防止代理卡住读取或返回无限数据。网络异常不附带原始 URL、签名或凭据进入错误响应和日志异常链。

满意堡或销售报表返回 429 后，两类网络请求共用 60 至 300 秒的冷却期。冷却期间需要访问远端的调用立即返回 429，并提示剩余等待时间。

## 验证与部署

- `ManyibaoProxyProviderTests`：实际 JSON 格式、认证、错误码、数量校验、公网地址、请求隔离及大小限制。
- `ManyibaoProxyPoolTests`：固定绑定、重启复用、认证加密和账号隔离、来源切换、并发保护及故障策略。
- `ManyibaoProxyClientTests`：所有认证和 BI 请求传递账号 ID，换代理重建会话，最多三次尝试。
- `ManyibaoProxyTunnelTests`：真实 CONNECT/TLS、代理自身 Basic 认证隔离、源站 401、MITM/域名错误拒绝、明文重定向拒绝及正文超时。
- `ManyibaoProxyMigrationTests`：独立 PostgreSQL schema 中验证 V34/V35、历史绑定、真实 MyBatis SQL、持久化及级联删除。

重启后端后 Flyway 自动执行迁移。后端需允许访问 `dps.kdlapi.com:443` 及提取到的公网代理端口。部署环境必须提供私有 API 链接；本地配置文件不进入 Docker 镜像。

2026-11-01 最终 72 项相关测试全部通过，无失败或跳过，后端 JAR 构建完成。使用项目实际 Java 代理池完成不含满意堡凭据的真实认证探测：移动端返回 HTTP/2 200，销售 BI 返回 HTTP/1.1 302，两端证书均验证通过；只提取一次代理并复用同一加密绑定，没有跟随 BI 重定向。此探测不代表已登录真实业务账号完成数据查询。
