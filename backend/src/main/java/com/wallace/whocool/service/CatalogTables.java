package com.wallace.whocool.service;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import com.wallace.whocool.common.ApiException;
import org.springframework.http.HttpStatus;

/** SQL 标识符仅来自此白名单；请求不能指定任意表或字段。 */
public final class CatalogTables {
    public record Field(String name, String label, String type, boolean required, boolean editable) {}
    public record Table(String name, String label, String description, boolean editable,
                        List<String> keys, boolean generatedKey, List<Field> fields) {}
    private static Field text(String name, String label, boolean required) { return new Field(name,label,"text",required,true); }
    private static Field number(String name, String label) { return new Field(name,label,"decimal",true,true); }
    private static Field read(String name, String label) { return new Field(name,label,"text",false,false); }
    public static final List<String> SPECIAL_STATUSES=List.of("_已下架","_料包","_无需记录","_包材","_礼品");
    public static final List<Table> ALL = List.of(
        new Table("catalog_pending_items","待完善","未完成资料统一存放于此，补齐并校验后转入对应正式资料。",false,List.of("id"),true,List.of(
            read("target_label","资料类型"),read("record_code","编码"),read("record_name","名称"),
            read("missing_labels","待补内容"),read("created_at","上报时间"))),
        new Table("catalog_products","商品","记录状态按配方自动计算，也可设置特殊状态；悬浮数量查看配方。",true,List.of("code"),false,List.of(
            text("code","商品编码",true),text("name","商品名称",true),new Field("status","状态","status",false,true))),
        new Table("catalog_materials","物料","标准单位用于配方用量与配送换算，修改前请核对关联资料。",true,List.of("code"),false,List.of(
            text("code","物料编码",true),text("name","物料名称",true),text("standard_unit","标准单位",false),new Field("unit_price","单价","decimal",false,false))),
        new Table("catalog_recipe_lines","配方明细","按商品汇总物料消耗，名称及单位自动关联主数据。",true,List.of("id"),true,List.of(
            read("id","记录编号"),text("product_code","商品编码",true),text("material_code","物料编码",true),number("quantity","每份用量"))),
        new Table("catalog_delivery_options","配送规格","配送编码与配送单位共同标识一条规格；不同单位分别维护换算系数。",true,List.of("delivery_code","delivery_unit"),false,List.of(
            text("delivery_code","配送编码",true),text("material_code","物料编码",true),
            text("delivery_name","配送名称",true),text("specification","规格",false),text("delivery_unit","配送单位",true),
            number("conversion_factor","换算系数"),text("conversion_unit","换算单位",false))),
        new Table("catalog_delivery_suppliers","配送供应商","按配送编码维护供应商、联系电话和保存条件。",true,List.of("delivery_code"),false,List.of(
            text("delivery_code","配送编码",true),text("material_name","配送名称",true),text("supplier_name","供应商",false),
            text("contact_phone","联系电话",false),text("storage_condition","保存条件",false))),
        new Table("catalog_supplier_materials","供应商","供应商物料资料；满意堡物料ID与内部物料编码分别维护。",true,List.of("manyibao_material_id"),false,List.of(
            text("manyibao_material_id","物料ID",true),text("material_name","物料名称",true),text("supplier_name","供应商",false),text("contact_phone","联系电话",false),text("storage_condition","保存条件",true)))
    );
    private static final Map<String,Table> BY_NAME = new LinkedHashMap<>();
    static { ALL.forEach(table -> BY_NAME.put(table.name(), table)); }
    public static Table require(String name) {
        Table table = BY_NAME.get(name);
        if (table == null) throw new ApiException(HttpStatus.NOT_FOUND,"CATALOG_TABLE_NOT_FOUND","资料类型不存在");
        return table;
    }
    private CatalogTables() {}
}
