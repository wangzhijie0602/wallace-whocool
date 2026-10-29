# 满意堡完整JSON缓存

完整接口回复直接保存在现有业务缓存中，不设置统一响应档案表。

- `demand_documents.raw_list_json`、`raw_detail_json`：完整要货列表及明细回复。
- `scrap_documents.raw_list_json`、`raw_detail_json` 和 `scrap_catalogs.raw_response_json`：按用户和满意堡账号隔离的完整报废列表、明细与品类目录回复。
- `inventory_documents.raw_list_json`、`raw_detail_json`：完整盘点列表及明细回复。
- `inventory_ledgers.raw_source_json`：创建台账时对应的完整盘点回复，后续刷新源单据不覆盖台账快照。

这些字段使用JSONB保存完整JSON结构，包含外层和当前未使用的字段。现有 `detail_json`、`source_json` 是页面计算用的派生数据。读取缓存不新增远端请求，满意堡请求协议与随机间隔不变。

V24曾引入统一响应档案。V25将其已保存数据迁回对应单据和台账，删除关联指针和统一档案表；V24作为已执行的数据库迁移历史保留，不再用于运行时缓存。

此前按用户要求清空的旧缓存和5份台账不会因本次调整恢复；账号、正式货物资料及待完善资料保留。
