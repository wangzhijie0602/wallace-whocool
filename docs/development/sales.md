# 销售实时查询

入口：主导航“销售”、概览“销售”卡片，页面 `/sales?accountId=<账号ID>`。

选择自己的满意堡账号与起止日期，点击“获取销售”。默认日期为上海时区当月1日至当天；允许同日查询。返回该范围（含首尾日）的菜品编码、菜品名称和销量，完整保留前导零、十进制精度及重复编码行。修改账号、日期或刷新页面均清除已有结果；失败不会显示旧结果或伪装成零销售。

## 网站接口

`POST /manyibao-accounts/{accountId}/sales/query`

需要网站登录及 CSRF，body：

```json
{"startDate":"2026-10-01","endDate":"2026-10-19"}
```

返回 `startDate`、`endDate`、`fetchedAt`（上海时区）和 `rows` 数组；每行为 `code`、`name`、字符串 `quantity`。响应设置 `Cache-Control: no-store`。日期必须为2000至2099年，且开始不晚于结束；账号归属取自当前网站会话，并在远端查询结束后复核账号是否被删除或修改。

每次点击均请求远端。销售没有 Mapper、缓存表或数据库迁移，不写入已有原始响应缓存，不将销售响应保存到磁盘或浏览器存储；仅复用现有满意堡认证会话。

## 满意堡协议

依据同目录 `hls月盘/sales_client.py` 与 `sales.py` 的销售查询实现，由 Java 复现：

1. 使用现有满意堡登录链路取得会话，读取 `/upcp/user/info` 的 `loginUser.sysUser`，校验账号与门店，并提取必要 BI 查询上下文。
2. POST `/report/module/load_modules`，body为 `{"language":"zh"}`，确认模块14607指向固定销售分享页。
3. 在 `https://hkbi2.whocool.cn/dashboard/a491bc2e2ad0fc0a5002c70d2a68bed3` 建立按账号隔离的 Cookie 会话，从 HTML meta 读取 CSRF，后续查询复用。
4. POST `/api/dashboardShare/a491bc2e2ad0fc0a5002c70d2a68bed3/dashboard/d_ada15-64ehfiyz-3235bk/chart-data/dc_ada15-2i3vswv7-28dg4k`。

条件为 `select1=1`（门店）、`select=3`（单品+明细）、`date1=开始日期`、`date2=结束日期`。用户与门店上下文只从服务端登录信息生成。BI请求不携带满意堡令牌、密码或移动端签名；不跟随重定向，沿用所有满意堡请求共用的串行随机间隔及429冷却。

业务响应必须 `status=0` 且具有 `item_num`、`item_name`、`item_count` 列。只有明确标记 `isDataEmpty=true` 且 rows、columns 均为空时才接受无列空报表；缺列、非法销量、认证失败等全部报错，避免展示部分或错误销售。

## 验证

- `SalesClientTests`：本地 HTTP 替身验证完整移动端到BI链路、日期条件、重复实时查询、Cookie隔离、敏感头隔离、精确销量、空数据、损坏响应、权限、429、重定向及账号变更。
- `frontend/tests/e2e/sales.spec.ts`：浏览器验证日期范围、重复获取、刷新不恢复结果、同日范围、门店切换丢弃旧请求、空数据和失败提示。
- 本次未使用真实满意堡账号完成线上联调，线上可用性仍受该账号的报表权限和上游服务影响。

## 历史抓包核对（2026-10-30，已由下方最新基准替代）

直接扫描 `hls月盘/out` 的958个 `flow.json`，定位到18条目标销售BI请求（页面GET及多种报表POST），其中10条为本功能使用的 `select=3` 单品+明细请求。核对使用 `request.bin`、`response.bin` 原始内容，并非 Python 客户端生成的主动销售输出。

首次实现与业务正文匹配，但BI请求特征存在差异，已修正：

| 项目 | 原始抓包及修正后的行为 |
| --- | --- |
| BI协议 | HTTP/1.1；移动端认证与权限请求仍使用HTTP/2 |
| User-Agent | 完整微信WebView头，BI专用 `miniProgram/wxa143c11ac11ddcf1` 后缀 |
| 页面GET | 原始HTML Accept、导航类型 Sec-Fetch-*、Upgrade-Insecure-Requests；不增加原包不存在的Origin/Referer |
| 报表POST | `application/json;charset=UTF-8`、JSON Accept、同源 Sec-Fetch-*、Origin |
| 压缩与语言 | `gzip, deflate, br`、`zh-CN,zh;q=0.9` |
| Referer | 当前账号上下文及URL编码的conditions，包含本次起止日期和select=3 |
| 正文 | querys、conditions、conditionsDisplayValue、resourceHash、pageHash的顺序及各条件对象顺序与原包一致 |
| 响应 | status=0、item_num/item_name字符串及item_count数值；10份原始响应均满足契约 |

脱敏契约为 `backend/src/test/resources/manyibao/native-sales-contract.json`，保留来源flow路径、原始请求与响应SHA-256，覆盖页面、跨日销售171行、同日销售80行。测试通过本地HTTP服务检查客户端实际发送的协议、请求头、正文原文、日期条件和响应解析，不仅比较构造参数。提取脚本为 `scripts/extract-manyibao-sales-contract.py`。

边界：这些是HTTP应用层特征对照，不能宣称Java与微信浏览器的TLS指纹、头顺序或整个网络数据包逐字节相同。Host与Content-Length由HTTP客户端生成，HTTP/1.1保持连接使用协议默认语义。首次建立会话使用新的独立Cookie容器；Cookie与CSRF来自当前会话并可供后续查询复用，不复用历史抓包。移动端共享请求头继续采用项目较新原始抓包的376版来源页；本次销售历史抓包中的来源页为375版，这是已知版本差异。账号、密码、令牌、签名时间、门店、日期均来自当前请求或会话。

完成后端133项测试；尚未发送真实账号销售请求进行线上抓包复核。

## 当前抓包基准：20261030-022129-ca6fa544

按用户指定，销售契约现仅从 `hls月盘/out/20261030-022129-ca6fa544` 提取，不再扫描整个out后选取较旧样本。该批次共16条请求，关键记录为：

| 流ID | 用途 | 核对结果 |
| --- | --- | --- |
| 2421ed15-54e0-42e7-bcca-9ab87aa1d384 | BI页面GET | HTTP/1.1，完整微信UA及miniProgram后缀，导航请求头一致 |
| 3c44785b-b25f-4801-8f03-fd6d6f2ce0be | 报表权限 | HTTP/2，language=zh，376版来源页，固定模块14607 |
| 5b4e87ed-4155-463d-8b71-0a8ae2b7db7d | 2026-10-01至2026-10-29单品+明细 | select=3，150行，状态与三列字段契约一致 |
| d8637afb-26d6-4019-8ea2-a288e3662706 | 2026-10-29同日单品+明细 | select=3，69行，状态与三列字段契约一致 |

最新UA使用 `UnifiedPCWindowsWechat(0xf2541f38) XWEB/25799`，销售的资料/权限查询及BI请求均已更新；BI再追加 `miniProgram/wxa143c11ac11ddcf1`。其他功能的请求保持其已有协议契约。最新抓包已确认移动端来源页为376，先前历史样本的375版差异不再适用于当前销售基准。既有登录过程仍采用单独登录抓包契约，本批次不含登录请求。

同批的 `8c178bb9-916e-4167-9b1d-2332414b14f9` 是select=1（单品）的13行响应；另一个chart资源及condition-data属于报表页面辅助请求。本功能仍按既定的select=3获取单品+明细，不混入其他报表的结果。

`native-sales-contract.json`已更新为该批次的4份脱敏请求契约，包含原始文件摘要和来源目录标记。SalesClientTests验证本地实际发送的BI请求正文、HTTP/1.1、关键请求头、Referer条件及150/69行响应解析，并额外核对最新移动端权限请求头和正文。该验证不使用历史令牌，也未发送线上查询。

## BI Cookie/CSRF会话复用

最新抓包中，页面首次GET已携带Cookie，之后三次销售主报表查询的Cookie和csrf-token各自相同，期间没有Set-Cookie更新。因此可确认同一报表会话内复用；无法据此确定跨启动持久化策略或完整过期时间。个别辅助请求使用另一CSRF值，不能声称所有BI请求都使用同一个CSRF值。

网页后端现按满意堡账号隔离复用BI Cookie与CSRF，仅保存在内存中，不持久化。会话绑定网站账号所属人、满意堡登录会话及当前门店查询上下文；更换密码、重新登录或上下文改变时重新建立。每次查询仍重新确认门店与报表权限，销售响应始终实时获取。

满意堡Token采用12小时闲置清理，BI Cookie/CSRF采用2小时闲置清理，查询时清理到期会话；使用账号调用满意堡时重置Token闲置计时，成功查询延长BI闲置期限。持续活跃的满意堡Token不受固定12小时总寿命限制。Cookie的Max-Age、Expires及服务端删除由CookieManager处理，关键Cookie消失时重新建立BI会话。Cookie与CSRF配套复用，重启后均清空。

移动端HTTP或业务code明确为401时，清除旧Token及绑定的BI会话，重新登录并重试原只读请求一次；新登录失败或重试仍失效即停止。HTTP或业务code为403按权限不足处理，其他业务失败保留有效Token，不根据模糊错误信息反复重登。

BI的HTTP401或HTTP403且响应code明确为EBADCSRFTOKEN/INVALID_CSRF_TOKEN时，已复用会话重建并重试一次。普通403按权限不足提示，不重建；网络、429、普通业务或数据格式错误不自动重试，也不据此判定会话过期。销售数据始终实时请求，不缓存到数据库。

会话测试使用可推进时钟，验证超过12小时持续活跃仍只登录一次、31分钟后BI仍复用、2小时闲置仅重建BI会话、Token闲置11小时59分仍复用、满12小时闲置后重新登录，以及凭据隔离、单次重登、CSRF恢复、服务器Cookie删除、权限错误与业务错误不触发重登。当前Token没有可读取的服务端到期声明，因此以明确失效响应为依据；本地闲置期限不代表上游有效期。
