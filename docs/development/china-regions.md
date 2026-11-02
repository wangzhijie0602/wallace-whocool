# 中国大陆省市数据

账号地区使用仓库根目录 `shared/china-regions.json`，前端搜索选择和后端编码校验读取同一份数据。运行时不调用外部接口。

数据来源：[Administrative-divisions-of-China](https://github.com/modood/Administrative-divisions-of-China)，固定提交 `c49d495b40ac73eb1a66f6eeae5f8fd10696f035` 的 [pca-code.json](https://github.com/modood/Administrative-divisions-of-China/blob/c49d495b40ac73eb1a66f6eeae5f8fd10696f035/dist/pca-code.json)。上游按2023年统计用区划代码整理，并说明2024年10月起不再更新该统计数据。使用其 [WTFPL许可](https://github.com/modood/Administrative-divisions-of-China/blob/c49d495b40ac73eb1a66f6eeae5f8fd10696f035/LICENSE)。这是一份注明来源的离线快照，不声称实时同步行政区划调整。

转换后包含31个省级行政区（含直辖市、自治区）与369个二级候选。地级市、自治州、地区、盟保留原名称；四个直辖市的二级候选使用直辖市本名；省或自治区直辖县级行政单位直接列入所属省的二级候选，避免只显示泛称“省直辖县级行政区划”。省编码使用两位字符串，城市候选使用六位字符串。不包含港澳台。

更新时从固定上游版本重新生成省市树，保留现有编码，复查改名、撤并及新增行政区，并运行地区校验与账号保存测试。前端平铺下拉框展示省份或城市本名，城市不重复显示省份前缀；直辖市去除同名重复项，按名称搜索，地区必填；后端拒绝不存在的编码和跨省城市组合。
