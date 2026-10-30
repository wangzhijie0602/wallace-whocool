# 销售记录与原材料耗用

入口为主导航和概览“销售”，页面 `/sales?accountId=<账号ID>`。

## 获取与我的销售

选择自己的满意堡账号及日期范围，点击“获取销售”。每次点击均实时查询上游，成功后保存一条独立记录并自动打开“销售与原材料耗用”弹窗。重复获取同一范围不会覆盖历史记录；空销售也会保存，失败或不完整响应不产生记录。

日期选择器下方的“我的销售”列出该账号的历史获取记录，显示日期范围、获取时间和明细条数，每页10条。修改日期不会删除记录；切换门店读取对应账号列表。刷新网页后仍可打开历史记录，无需重新调用满意堡。

## 弹窗

- 原材料耗用：按物料编码、单位精确汇总的耗用数量。
- 耗用明细：菜品编码/名称、销量、物料编码/名称、单份用量、单位和耗用数量。
- 原始数据：完整销售行，保留编码前导零、重复编码、零销量和负销量。
- 待完善 / 特殊分类：编码未匹配、缺少配方、配方单位缺失，以及特殊分类排除说明。
- 原始JSON：查看并下载获取时完整的上游JSON原文。

耗用=销量×数据库配方单份用量，用BigDecimal精确乘加，不经浮点数。商品按编码精确匹配，不凭名称推断。特殊分类依照hls月盘规则不计入耗用；配方单位不完整的商品整条排除，不显示部分耗用冒充完整结果。不同物料或单位不混算。

每次获取或重新打开记录均以当前数据库配方计算，配方修改后耗用结果可变化；原始销售JSON保持不变。派生的销售行和耗用结果不另存数据库。

## 数据保存与归属

V31新增 `sales_records`，保存UUID、网站所属用户、满意堡账号、起止日期、获取时间、行数和完整 `raw_response_json`。原文使用TEXT保存，保留原始空白及数值表示，并校验为有效JSON对象。销售原文作为唯一业务数据源。

保存前在事务内锁定并复核账号，防止获取期间凭据变更后写入旧结果。列表、读取均按当前登录用户及账号双重限定。复合外键约束归属，删除账号级联清理销售记录；已有销售记录的账号禁止改成另一登录名，仍可修改密码与备注。

## 网站接口

所有接口要求网站登录，均设置 `Cache-Control: no-store`。

| 接口 | 用途 |
| --- | --- |
| POST `/manyibao-accounts/{accountId}/sales/query` | 实时获取、保存原始JSON并返回弹窗详情；要求CSRF |
| GET `/manyibao-accounts/{accountId}/sales?page=1` | 分页读取“我的销售”，每页10条，不返回原始JSON |
| GET `/manyibao-accounts/{accountId}/sales/{id}` | 从保存的原件解析销售，并按当前配方计算耗用 |

获取请求body：`{"startDate":"2026-10-01","endDate":"2026-10-29"}`。支持首尾同日，日期为2000至2099年且开始不晚于结束。

详情返回 `record`（id/startDate/endDate/fetchedAt/lineCount）、`rows`、`usage`（materials/details/issues）和 `rawResponseJson`。数量均以十进制字符串传给前端，原始JSON以字符串保留原文，不先由浏览器转浮点再下载。

## 上游协议与会话

当前基准为用户指定的 `hls月盘/out/20261030-022129-ca6fa544`。直接读取flow.json、request.bin及response.bin生成脱敏契约，包含原始请求响应SHA-256；不从Python主动获取输出构造原包。

- 移动端读取用户信息和 `/report/module/load_modules`，body为 `{"language":"zh"}`，确认模块14607及固定销售分享地址，使用HTTP/2和376版来源页。
- BI页面GET：`https://hkbi2.whocool.cn/dashboard/a491bc2e2ad0fc0a5002c70d2a68bed3`。
- BI报表POST：`/api/dashboardShare/a491bc2e2ad0fc0a5002c70d2a68bed3/dashboard/d_ada15-64ehfiyz-3235bk/chart-data/dc_ada15-2i3vswv7-28dg4k`。
- 条件为select1=1（门店）、select=3（单品+明细）、date1及date2。用户上下文从服务器登录信息取得，Referer含URL编码的本次条件。
- BI为HTTP/1.1，使用最新微信UA的 `UnifiedPCWindowsWechat(0xf2541f38) XWEB/25799` 及miniProgram后缀、原始Accept/Content-Type/Sec-Fetch/压缩/语言头和稳定JSON字段顺序。
- 业务状态要求status=0以及item_num、item_name、item_count三列；明确isDataEmpty且rows/columns皆空时接受空结果。

最新跨日原始响应150行，同日原始响应69行。`native-sales-contract.json`和 `extract-manyibao-sales-contract.py`保留来源证据及脱敏测试数据。HTTP应用层契约对齐不代表Java与微信的TLS指纹、头顺序和网络包逐字节相同。

满意堡Token闲置12小时、BI Cookie/CSRF闲置2小时后于下次查询时清理；使用账号调用满意堡会重置Token闲置计时，成功查询延长BI闲置期限。Cookie遵守服务端Max-Age/Expires及删除指令。会话仅存内存，不写数据库、不回放历史抓包凭据。

明确401时允许重新认证并重试一次；BI明确CSRF失效时重建一次。普通403、限流、网络与业务错误不触发盲目重登或循环重试。

## 验证

- SalesClientTests：原始请求契约、精度、账号隔离、会话闲置边界、Cookie删除和失效恢复。
- SalesUsageCalculatorTests：重复销售行、退货负销量、精确乘加、缺配方/缺单位/特殊分类排除。
- salesRecordsPersistOriginalJsonRecalculateRecipesAndStayAccountScoped：隔离数据库schema和真实HTTP验证原始JSON原文保存、配方更新重算、刷新读取、跨用户/账号隔离、重复获取、无效数据不落库和级联清理。
- 前端sales.spec.ts：获取后弹窗、历史记录恢复、重复获取、原始JSON下载、空数据、失败保留记录、迟到响应、分页及手机布局。
