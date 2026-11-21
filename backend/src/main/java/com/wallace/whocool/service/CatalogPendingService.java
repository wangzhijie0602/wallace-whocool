package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class CatalogPendingService {
    private final JdbcTemplate jdbc;
    private final CatalogAdministrationService catalog;
    private final JsonMapper json;
    public CatalogPendingService(JdbcTemplate jdbc,CatalogAdministrationService catalog,JsonMapper json) {
        this.jdbc=jdbc;this.catalog=catalog;this.json=json;
    }
    /** 以同一数据库快照读取待完善资料的总数与当前页，避免并发完成时分页结果不一致。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CatalogAdministrationService.Page list(long actor, int page, int size, String query, String targetTable) {
        var tables=catalog.tables(actor);
        if(page<1 || page>1000000 || size<1 || size>100 || query==null || query.length()>200)
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","分页或搜索条件不符合要求");
        if (targetTable == null || (!targetTable.isEmpty()
                && tables.stream().noneMatch(table -> table.editable() && table.name().equals(targetTable))))
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","待完善资料类型不符合要求");
        String pattern="%"+query.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        String where=" WHERE (data::text ILIKE ? ESCAPE '!' OR target_table ILIKE ? ESCAPE '!')";
        var args=new ArrayList<Object>(List.of(pattern,pattern));
        if (!targetTable.isEmpty()) {
            where+=" AND target_table=?";
            args.add(targetTable);
        }
        long total=jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items"+where,Long.class,args.toArray());
        if (total == 0) {
            return new CatalogAdministrationService.Page(List.of(), total, page, size);
        }
        args.add(size);
        args.add((long)(page-1)*size);
        String sql = """
                SELECT id, target_table, record_key, data, missing_fields, action, source_json, created_at,
                       xmin::text AS version
                FROM catalog_pending_items
                """ + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?";
        var rows = jdbc.query(sql,
            (rs,index)->{
                var table=CatalogTables.require(rs.getString("target_table"));
                Map<String,String> data=stringMap(rs.getString("data")),key=stringMap(rs.getString("record_key"));
                Map<String,String> row=new LinkedHashMap<>();
                row.put("action",rs.getString("action"));row.put("id",rs.getString("id"));row.put("version",rs.getString("version"));
                row.put("target_table",table.name());row.put("target_label",table.label());
                row.put("record_code",String.join(" / ",key.values()));
                row.put("record_name",List.of("name","delivery_name","material_name","product_code").stream().map(data::get).filter(Objects::nonNull).findFirst().orElse(""));
                List<String> missing = json.readTree(rs.getString("missing_fields")).valueStream()
                        .map(JsonNode::asString).toList();
                String missingLabels = table.fields().stream()
                        .filter(field -> missing.contains(field.name()))
                        .map(CatalogTables.Field::label)
                        .collect(Collectors.joining("、"));
                row.put("missing_labels",missingLabels.isEmpty()?"待管理员确认":missingLabels);
                if(rs.getString("source_json")!=null) {
                    var source=json.readTree(rs.getString("source_json"));
                    String type=source.path("type").asString("");
                    row.put("source_type",type);
                    boolean demandSource=type.equals("demand_supplier") || type.equals("demand_delivery_supplier");
                    row.put("source_label",(demandSource?"要货：":"盘点：")+source.path("storeName").asString("")+" · "+source.path("date").asString("")+" · "+source.path("billNo").asString(""));
                }
                row.put("data_json",json.writeValueAsString(data));row.put("keys_json",json.writeValueAsString(key));
                row.put("created_at", rs.getObject("created_at", OffsetDateTime.class).toString());
                return row;
            },args.toArray());
        return new CatalogAdministrationService.Page(rows,total,page,size);
    }
    /** 校验草稿版本并处理正式资料，成功后在同一事务中移除草稿。 */
    @Transactional
    public void complete(long actor,long id,CatalogAdministrationService.Mutation request) {
        catalog.tables(actor);
        // 与要货上报取得相同的锁，防止完成过程中又生成同一条待完善资料。
        jdbc.execute("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE");
        var rows=jdbc.queryForList("SELECT target_table,record_key::text AS record_key,action,base_version,xmin::text AS version FROM catalog_pending_items WHERE id=? FOR UPDATE",id);
        if(rows.isEmpty() || request==null || !Objects.equals(rows.getFirst().get("version"),request.version()))
            throw new ApiException(HttpStatus.CONFLICT,"CATALOG_CONFLICT","待完善资料已被处理或修改，请刷新后重试");
        var row=rows.getFirst();var table=CatalogTables.require((String)row.get("target_table"));
        var key=stringMap((String)row.get("record_key"));
        if(!table.editable() || request.values()==null || key.entrySet().stream().anyMatch(entry->!Objects.equals(entry.getValue(),request.values().get(entry.getKey()))))
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","资料类型或编码不符合要求");
        // 复用正式表的字段白名单、必填、数值、外键及权限校验；失败时待完善内容原样保留。
        if (table.name().equals("catalog_delivery_suppliers")) {
            completeDeliverySupplier(actor,key,request.values());
        } else if("update".equals(row.get("action")) && !table.name().equals("catalog_delivery_options")) {
            var values=new LinkedHashMap<>(request.values());var formalKey=new LinkedHashMap<String,String>();
            for(String field:table.keys()) {formalKey.put(field,values.remove(field));}
            catalog.update(actor,table.name(),new CatalogAdministrationService.Mutation(formalKey,values,(String)row.get("base_version")));
        } else catalog.create(actor,table.name(),new CatalogAdministrationService.Mutation(null,request.values(),null));
        jdbc.update("DELETE FROM catalog_pending_items WHERE id=?",id);
    }
    private void completeDeliverySupplier(long actor,Map<String,String> key,Map<String,String> submitted) {
        var current=jdbc.queryForList("""
            SELECT supplier_name,contact_phone,storage_condition,xmin::text AS version
            FROM catalog_delivery_suppliers WHERE delivery_code=? FOR UPDATE
            """,key.get("delivery_code"));
        var required=CatalogAdministrationService.DELIVERY_SUPPLIER_FIELDS;
        if (current.isEmpty()) {
            requireSupplierFields(submitted,required);
            catalog.create(actor,"catalog_delivery_suppliers",new CatalogAdministrationService.Mutation(null,submitted,null));
            return;
        }
        var existing=current.getFirst();
        // 上报后正式资料可能已有更新，只允许填充当前仍为空的字段。
        var missing=required.stream().filter(field -> !hasText((String)existing.get(field))).toList();
        if (missing.isEmpty()) return;
        requireSupplierFields(submitted,missing);
        var values=new LinkedHashMap<String,String>();
        missing.forEach(field -> values.put(field,submitted.get(field)));
        catalog.fillDeliverySupplier(actor,new CatalogAdministrationService.Mutation(key,values,(String)existing.get("version")));
    }

    private static void requireSupplierFields(Map<String,String> values,List<String> fields) {
        if (fields.stream().anyMatch(field -> !hasText(values.get(field)))) {
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","请补齐供应商、联系电话和保存条件");
        }
    }

    private static boolean hasText(String value) { return value!=null && !value.isBlank(); }

    private Map<String,String> stringMap(String value) {
        Map<?,?> raw=json.readValue(value,Map.class);Map<String,String> result=new LinkedHashMap<>();
        raw.forEach((key,item)->result.put(key.toString(),item==null?null:item.toString()));return result;
    }
}
