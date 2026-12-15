# 满意堡原生小程序请求核对

## 对照来源

本次只以 `hls月盘/out` 下原始抓包的 `flow.json`、`request.bin`、`response.bin` 为请求契约来源，不以 Python 客户端作为协议依据。

使用原生小程序376版成功响应的样本，五个接口分别来自：

| 请求 | 抓包会话 / flow |
| --- | --- |
| 登录 | `20261019-164851-5fac4eb1/盘点/80e63218-31dc-4adf-9e23-324321ea2425` |
| 登录用户验证 | `20261019-164851-5fac4eb1/盘点/d96624a3-7968-45d6-aae3-05e66136b1de` |
| 月盘列表 | `20261019-163102-18bedf31/盘点/928fce23-2db6-4af9-be70-538de89b4165` |
| 月盘明细 | `20261019-163102-18bedf31/盘点/cc71d679-58b7-42d6-aad6-6f3339592756` |
| 配送/要货列表 | `20261019-125928-75c21840/要货/f8e72e48-42e7-4f05-88f2-b85bbb05a239` |

脱敏契约保存在 `backend/src/test/resources/manyibao/native-request-contract.json`，记录原文件及请求/响应字节的SHA-256，保留HTTP方法、路径、字段类型和顺序、业务请求头与响应压缩类型。密码、账号、token、code、单据ID等以测试值替换，不保存真实凭据或业务响应内容。

可重新从抓包提取：

```powershell
python scripts/extract-manyibao-native-contract.py 'E:\root\Documents\codex\hls月盘\out' backend/src/test/resources/manyibao/native-request-contract.json
```

该脚本只解析抓包文件，不导入HLS客户端，不发网络请求，不修改源抓包。

## 已对齐的HTTP请求内容

- 地址固定为 `https://mobile.whocool.cn`，保持接口路径及GET/POST方法不变；生产必须协商到HTTP/2，否则明确报错，不悄悄降级。
- 移动端和销售 BI 的 HTTPS 出口统一经账号持久绑定的 CONNECT 代理；更换只发生在连接或 TLS/协议故障时，禁止直连及证书校验降级，见 [账号固定代理](manyibao-proxy.md)。
- 签名查询参数顺序为 `method`、`reqtime`、`sign`。逐份校验原始抓包的签名确实符合当前HMAC-SHA1算法；时间戳每次生成，签名跟随当次时间戳。
- 登录JSON字段顺序为 `passWord`、`userName`、`code`，保留当前账号和密码值。
- 登录后的 `x-token-mini` 和 `x-token` 使用本次登录返回的同一个token；登录请求不附加它们。
- 用户验证使用GET、空正文，同时发送原生抓包中的JSON Content-Type。
- 月盘列表保留 `stockType=month_inventory`、10条分页和 `desc=id`；明细保留字符串类型 `id` 及 `operationType=查看`。
- 要货列表保留 `billType=YQS,DQS` 及30条分页。字段顺序、数字/字符串类型、无额外空白的UTF-8 JSON与抓包一致。
- 使用抓包中的完整Windows微信User-Agent、`xweb_xhr=1`、376版Referer、`Accept=*/*`、`Sec-Fetch-*`、`Accept-Language`、`Priority`。
- `Accept-Encoding` 为 `gzip, deflate, br`，并真正支持三种响应解压；保留压缩前32MiB和解压后大小限制，防止压缩绕过限制。
- Content-Length由本次UTF-8正文自动计算；HTTP/2的authority由固定目标主机产生，不复用历史包的字节数或动态认证值。

## code特征与核对边界

用户已明确允许生成与小程序特征一致的字符串。四份原生登录样本的共同特征为：32位、以0开头、只包含ASCII字母与数字，并同时包含大写和小写字母。当前使用SecureRandom生成符合这些特征的新值，不回放历史code，也不宣称该值由微信授权接口签发。

HTTP请求内容对齐不表示复制整套微信运行环境：Java与微信的TLS握手、HTTP/2帧设置与头压缩、底层头字段顺序及整个小程序启动时的请求调度不做字节级仿真。网页保留自己的账号隔离、会话缓存和按账号独立计算的 600–1200ms 随机发送间隔；未为模拟小程序启动序列而增加无关接口或日志写入。

当前网页还新增下述两个配送明细接口，以及报废列表、详情和品类目录，共十个满意堡接口；尚未迁移的销量等接口不在已实现核对范围内。报废请求使用 `native-scrap-contract.json` 对照原始小程序抓包，保留每页10条及原生正文顺序，详见[报废单据](scrap.md)。

## 验证

`ManyibaoRequestContractTests` 将Java真实发往本地接收器的五类请求与脱敏原生样本比较：完整业务请求头、方法、路径、签名参数、code特征、UTF-8正文字节；并验证gzip/deflate/Brotli解压、解压后大小上限和Retry-After处理。

本地接收器是HTTP/1.1，因此测试中只排除由本地接收地址产生的Host；原生HTTP/2的实际协商由生产请求路径强制检查，并需通过真实业务查询验证。不会将本地HTTP/1.1测试冒称为微信HTTP/2帧抓包一致。
本次验证结果：原生请求契约与压缩4项、要货协议/账号策略4项、盘点协议7项均通过；另有6项真实HTTP账号隔离与盘点回归通过，均无失败或跳过。最终code特征调整后重新执行前15项并重新打包。

2026-10-28以当前网页已登录账号验证更新后的运行包：重新登录满意堡及用户验证成功，要货返回首批30/2696张配送单（5张归类货单），盘点返回首批10/47张月盘单。生产请求路径强制HTTP/2且可正常读取原生压缩响应；真实盘点明细未在该页面验证中重新获取，其请求契约由对照测试覆盖。


要货首次加载第 1 页，后续触底逐页获取；改变的是请求发起时机与随机间隔，不改变每条原生请求的内容。发送点在随机等待完成后才生成新的reqtime/sign，避免等待导致时间戳过期。


## 配送明细与缓存扩展

合并明细 `POST /pss/applets/business/deliver/getMergeOne` 直接依据原始抓包 `20261019-125928-75c21840/要货/481fa997-998f-4c7e-81fc-b784e742b49a/flow.json`，正文仅含字符串id。脱敏契约为 `native-demand-merged-contract.json`，只保留预先列明的安全请求头及测试替代值，不复制未知头、Cookie或凭据。

`20261109-221522-90950396` 抓包确认 `YS` 同样使用 `getMergeOne`。配送列表中的 `upBillNo` 对应司机送货单的完整 `billNo`，请求体的 `id` 为关联的 `XC` 配送子单 ID。响应的 `mergeInfoList` 列出子单，货物行的 `billId` 关联各子单。

单张配送及历史空合并回退使用 `POST /pss/applets/business/deliver/get_one`，正文同为字符串id。在当前out样本中没有找到该接口的原始请求，因此不将它描述为已与原始抓包逐字节核对；其固定请求头和签名使用同一客户端，读取与回退行为由本地协议测试和真实普通配送单查询验证。

`DemandDetailClientTests` 覆盖合并原生契约、去重、普通配送、空合并回退和越权/错误子单拒绝。数据库命中时不发起上述请求。同账号请求从上次发送起计算间隔，网络耗时计入间隔，不同账号可并发发送，具体缓存及汇总语义见要货文档。
