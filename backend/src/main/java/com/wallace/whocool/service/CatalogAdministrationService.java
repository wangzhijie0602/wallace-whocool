package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogAdministrationService {
    private static final int MAX_FIELD_LENGTH = 4_000;
    private static final int MAX_DECIMAL_PRECISION = 28;
    private static final int MAX_DECIMAL_SCALE = 8;
    static final List<String> DELIVERY_SUPPLIER_FIELDS=List.of("supplier_name","contact_phone","storage_condition");
    public record Page(List<Map<String,String>> items, long total, int page, int size) {}
    public record Mutation(Map<String,String> keys, Map<String,String> values, String version) {}
    private final JdbcTemplate jdbc;
    private final AccountAuthorization authorization;
    private final CatalogRecipeService recipes;
    public CatalogAdministrationService(JdbcTemplate jdbc, AccountAuthorization authorization,CatalogRecipeService recipes) { this.jdbc=jdbc; this.authorization=authorization;this.recipes=recipes; }

    private void requireAdmin(long actor) {
        authorization.requireAuthority(actor, "catalog:manage");
    }

    public List<CatalogTables.Table> tables(long actor) { requireAdmin(actor); return CatalogTables.ALL; }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page list(long actor, String name, int page, int size, String query) {
        return list(actor,name,page,size,query,"");
    }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Page list(long actor, String name, int page, int size, String query, String status) {
        requireAdmin(actor);
        var table=CatalogTables.require(name);
        if(status==null || (!status.isEmpty() && (!name.equals("catalog_products") ||
                !(List.of("已记录","未记录").contains(status) || CatalogTables.SPECIAL_STATUSES.contains(status))))) invalid("商品状态筛选条件不符合要求");
        if(name.equals("catalog_recipe_lines")) return recipes.list(actor,page,size,query);
        if (page<1 || page>1000000 || size<1 || size>100 || query==null || query.length()>200) invalid("分页或搜索条件不符合要求");
        var args=new ArrayList<Object>();
        String where="";
        if (!query.isBlank()) {
            String pattern="%"+query.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";
            where=" WHERE ("+table.fields().stream().map(f -> "COALESCE("+f.name()+"::text,'') ILIKE ? ESCAPE '!'").collect(Collectors.joining(" OR "))+")";
            table.fields().forEach(f -> args.add(pattern));
        }
        boolean products=name.equals("catalog_products");
        if(!status.isEmpty()) {
            where+=(where.isEmpty()?" WHERE ":" AND ")+"status=?";
            args.add(status);
        }
        String relation=products ? "catalog_product_recipes" : name;
        long count=jdbc.queryForObject("SELECT count(*) FROM "+relation+where,Long.class,args.toArray());
        if (count == 0) {
            return new Page(List.of(), count, page, size);
        }
        args.add(size); args.add((long)(page-1)*size);
        var items=jdbc.query("SELECT "+columns(table)+(products ? ",version,status_override,recipe_line_count::text,recipe_summary" : ",xmin::text AS version")+" FROM "+relation+where+" ORDER BY "+String.join(",",table.keys())+" LIMIT ? OFFSET ?",
            (rs,index) -> {
                Map<String,String> row=new LinkedHashMap<>();
                for (var field:table.fields()) row.put(field.name(),rs.getString(field.name()));
                row.put("version",rs.getString("version"));
                if(products) for(String key:List.of("status_override","recipe_line_count","recipe_summary")) row.put(key,rs.getString(key));
                return row;
            },args.toArray());
        return new Page(items,count,page,size);
    }

    @Transactional
    public void create(long actor, String name, Mutation request) {
        requireAdmin(actor);
        var table=writable(name);
        var values=validate(table,request,true);
        var fields=new ArrayList<>(values.keySet());
        var parameters=new ArrayList<Object>(values.values());
        if(name.equals("catalog_recipe_lines")) CatalogRecipeService.lockProducts(jdbc,List.of((String)values.get("product_code")));
        try {
            jdbc.update("INSERT INTO "+name+" ("+String.join(",",fields)+") VALUES ("+fields.stream().map(f -> "?").collect(Collectors.joining(","))+")",parameters.toArray());
        } catch (DataIntegrityViolationException ex) { throw conflict("编码已存在、关联商品或物料不存在，或字段不符合要求，请核对后保存"); }
    }

    @Transactional
    public void update(long actor, String name, Mutation request) {
        requireAdmin(actor);
        var table=writable(name);
        updateFields(table,request,validate(table,request,false));
    }

    void fillDeliverySupplier(long actor, Mutation request) {
        requireAdmin(actor);
        var table=CatalogTables.require("catalog_delivery_suppliers");
        var fields=table.fields().stream().filter(field -> DELIVERY_SUPPLIER_FIELDS.contains(field.name())
                && request.values().containsKey(field.name())).toList();
        updateFields(table,request,validate(table,request,fields));
    }

    private void updateFields(CatalogTables.Table table, Mutation request, Map<String,Object> values) {
        var parameters=new ArrayList<Object>(values.values());
        String where=keys(table,request,parameters);
        if(table.name().equals("catalog_recipe_lines")) lockRecipe(request,(String)values.get("product_code"));
        try {
            int count=jdbc.update("UPDATE "+table.name()+" SET "+values.keySet().stream().map(f -> f+"=?").collect(Collectors.joining(","))+where,parameters.toArray());
            if (count!=1) throw conflict("该记录已被修改或删除，请刷新后重新编辑");
        } catch (DataIntegrityViolationException ex) { throw conflict("关联商品或物料不存在，或字段不符合要求，请核对后保存"); }
    }

    @Transactional
    public void delete(long actor, String name, Mutation request) {
        requireAdmin(actor);
        var table=writable(name);
        var parameters=new ArrayList<Object>();
        String where=keys(table,request,parameters);
        if(name.equals("catalog_recipe_lines")) lockRecipe(request,null);
        try {
            if (jdbc.update("DELETE FROM "+name+where,parameters.toArray())!=1)
                throw conflict("该记录已被修改或删除，请刷新后重试");
        } catch (DataIntegrityViolationException ex) { throw conflict("这条资料仍被配方或配送规格引用，请先处理关联记录"); }
    }

    private CatalogTables.Table writable(String name) {
        var table=CatalogTables.require(name);
        if (!table.editable()) throw new ApiException(HttpStatus.FORBIDDEN,"CATALOG_READ_ONLY","原始导入资料仅供查阅，请在业务资料中维护");
        return table;
    }

    private Map<String,Object> validate(CatalogTables.Table table, Mutation request, boolean creating) {
        var allowed=table.fields().stream().filter(f -> f.editable() && (creating || !table.keys().contains(f.name()))).toList();
        return validate(table,request,allowed);
    }

    private Map<String,Object> validate(CatalogTables.Table table, Mutation request, List<CatalogTables.Field> allowed) {
        if (request==null || request.values()==null) invalid("请填写资料");
        Map<String,Object> result=new LinkedHashMap<>();
        if (!allowed.stream().map(CatalogTables.Field::name).collect(Collectors.toSet()).equals(request.values().keySet())) invalid("字段不符合要求，请刷新页面");
        for (var field:allowed) {
            String value=request.values().get(field.name());
            if (value!=null) value=value.strip();
            if (value != null && value.length() > MAX_FIELD_LENGTH) {
                invalid(field.label() + "不能超过" + MAX_FIELD_LENGTH + "个字符");
            }
            if (field.required() && (value==null || value.isEmpty())) invalid("请填写"+field.label());
            Object parsed=value==null || value.isEmpty() ? null : value;
            if(field.name().equals("status") && parsed!=null && !CatalogTables.SPECIAL_STATUSES.contains(parsed)) invalid("请选择自动记录状态或已有特殊状态，记录状态由配方决定");
            if (field.name().equals("storage_condition")) {
                if (table.name().equals("catalog_delivery_suppliers")) {
                    if (parsed!=null && !List.of("常温","冷藏","冷冻").contains(parsed)) invalid("保存条件只能选择常温、冷藏或冷冻");
                } else if (parsed==null || !List.of("常温","冷冻").contains(parsed)) invalid("保存条件只能选择常温或冷冻");
            }
            if ("decimal".equals(field.type())) {
                parsed = parseDecimal(value, field.label(), field.name().equals("conversion_factor"));
            }
            result.put(field.name(),parsed);
        }
        return result;
    }

    /** 逐行编辑和整份配方保存使用相同的精度及范围校验。 */
    static BigDecimal parseDecimal(String value, String label, boolean requirePositive) {
        if (value != null && value.length() <= MAX_FIELD_LENGTH) {
            try {
                BigDecimal number = new BigDecimal(value);
                int minimumSign = requirePositive ? 1 : 0;
                if (number.precision() <= MAX_DECIMAL_PRECISION
                        && number.scale() >= -MAX_DECIMAL_SCALE && number.scale() <= MAX_DECIMAL_SCALE
                        && number.signum() >= minimumSign) {
                    return number;
                }
            } catch (NumberFormatException ignored) {
                // 文本无法解析时与超出范围使用同一个表单错误。
            }
        }
        String range = requirePositive ? "大于零的数" : "非负数";
        throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                label + "须为有效" + range + "，最多" + MAX_DECIMAL_SCALE + "位小数");
    }

    private String keys(CatalogTables.Table table, Mutation request, List<Object> parameters) {
        if (request==null || request.keys()==null || !request.keys().keySet().equals(new HashSet<>(table.keys())) ||
            request.version()==null || !request.version().matches("[0-9]{1,10}")) invalid("记录凭证已失效，请刷新后重试");
        for (String key:table.keys()) {
            String value=request.keys().get(key);
            // V20 前存在空配送单位的历史行，需要用空键精确定位。
            boolean legacyUnit = table.name().equals("catalog_delivery_options") && key.equals("delivery_unit");
            if ((!legacyUnit && (value == null || value.isBlank()))
                    || (value != null && value.length() > MAX_FIELD_LENGTH)) {
                invalid("记录编码无效");
            }
            parameters.add(value);
        }
        parameters.add(request.version());
        return " WHERE "+table.keys().stream().map(k -> k+"::text IS NOT DISTINCT FROM ?").collect(Collectors.joining(" AND "))+" AND xmin::text=?";
    }
    private String columns(CatalogTables.Table table) { return table.fields().stream().map(CatalogTables.Field::name).collect(Collectors.joining(",")); }
    private void lockRecipe(Mutation request,String nextProduct) {
        var codes=new ArrayList<>(jdbc.queryForList("SELECT product_code FROM catalog_recipe_lines WHERE id::text=?",String.class,request.keys().get("id")));
        if(nextProduct!=null) codes.add(nextProduct);
        CatalogRecipeService.lockProducts(jdbc,codes);
    }
    private static void invalid(String message) { throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST",message); }
    private static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT,"CATALOG_CONFLICT",message); }
}
