package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogRecipeService {
    public record LineInput(String id,String materialCode,String quantity) {}
    public record Save(String version,List<LineInput> lines) {}
    public record Snapshot(String productCode,String productName,String version,List<Map<String,String>> lines) {}
    private final JdbcTemplate jdbc;
    private final AccountAuthorization authorization;
    public CatalogRecipeService(JdbcTemplate jdbc,AccountAuthorization authorization) {this.jdbc=jdbc;this.authorization=authorization;}
    private void admin(long actor) {
        authorization.requireAuthority(actor, "catalog:manage");
    }
    static ApiException error(HttpStatus status,String code,String message) {return new ApiException(status,code,message);}
    /** 跨商品移动配方行时按数据库编码顺序加锁，与整份保存使用同一个锁。 */
    static void lockProducts(JdbcTemplate jdbc, Collection<String> codes) {
        var uniqueCodes = codes.stream().filter(Objects::nonNull).distinct().toList();
        if (!uniqueCodes.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(uniqueCodes.size(), "?"));
            jdbc.queryForList("SELECT code FROM catalog_products WHERE code IN (" + placeholders
                    + ") ORDER BY code FOR UPDATE", String.class, uniqueCodes.toArray());
        }
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public CatalogAdministrationService.Page list(long actor,int page,int size,String query) {
        admin(actor);
        if(page<1 || page>1000000 || size<1 || size>100 || query==null || query.length()>200) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","分页或搜索条件无效");
        String pattern=pattern(query);
        String where=" WHERE recipe_line_count>0 AND (code ILIKE ? ESCAPE '!' OR name ILIKE ? ESCAPE '!' OR recipe_summary ILIKE ? ESCAPE '!')";
        long total=jdbc.queryForObject("SELECT count(*) FROM catalog_product_recipes"+where,Long.class,pattern,pattern,pattern);
        if (total == 0) {
            return new CatalogAdministrationService.Page(List.of(), total, page, size);
        }
        var rows=jdbc.query("SELECT code AS product_code,name AS product_name,recipe_summary,recipe_line_count::text,recipe_version FROM catalog_product_recipes"+where+" ORDER BY code LIMIT ? OFFSET ?",(rs,n)-> {
            Map<String,String> row=new LinkedHashMap<>();
            for(String key:List.of("product_code","product_name","recipe_summary","recipe_line_count","recipe_version")) row.put(key,rs.getString(key));
            return row;
        },pattern,pattern,pattern,size,(long)(page-1)*size);
        return new CatalogAdministrationService.Page(rows,total,page,size);
    }
    public List<Map<String,String>> choices(long actor,String kind,String query) {
        admin(actor);
        if (!List.of("products","materials").contains(kind) || query==null || query.length()>200) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","查询条件无效");
        String table=kind.equals("products") ? "catalog_products" : "catalog_materials";
        String unit=kind.equals("materials") ? "standard_unit" : "NULL::text";
        return jdbc.query("SELECT code,name,"+unit+" AS unit FROM "+table+" WHERE code ILIKE ? ESCAPE '!' OR name ILIKE ? ESCAPE '!' ORDER BY code LIMIT 50",(rs,n)-> {
            Map<String,String> row=new LinkedHashMap<>();row.put("code",rs.getString("code"));row.put("name",rs.getString("name"));row.put("unit",rs.getString("unit"));return row;
        },pattern(query),pattern(query));
    }
    private static String pattern(String query) {return "%"+query.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Snapshot get(long actor,String code) {admin(actor);return snapshot(code);}
    private Snapshot snapshot(String code) {
        var products=jdbc.queryForList("SELECT name,recipe_version FROM catalog_product_recipes WHERE code=?",code);
        if(products.isEmpty()) throw error(HttpStatus.NOT_FOUND,"PRODUCT_NOT_FOUND","商品不存在");
        var rows=jdbc.query("SELECT id::text,material_code,material_name,quantity::text,unit FROM catalog_recipe_details WHERE product_code=? ORDER BY id",(rs,n)-> {
            Map<String,String> row=new LinkedHashMap<>();row.put("id",rs.getString("id"));row.put("materialCode",rs.getString("material_code"));row.put("materialName",rs.getString("material_name"));row.put("quantity",rs.getString("quantity"));row.put("unit",rs.getString("unit"));return row;
        },code);
        return new Snapshot(code,(String)products.getFirst().get("name"),(String)products.getFirst().get("recipe_version"),rows);
    }
    /** 以锁内配方快照校验版本和条目标识，整份保存失败时回滚所有条目。 */
    @Transactional
    public void replace(long actor,String code,Save request) {
        admin(actor);
        if(request==null || request.lines()==null || request.lines().size()>500 || request.version()==null) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","配方内容无效");
        lockProducts(jdbc,List.of(code));
        var current=snapshot(code);
        if(!current.version().equals(request.version())) throw error(HttpStatus.CONFLICT,"CATALOG_CONFLICT","配方已被修改，请重新打开后编辑");
        Set<String> known=new HashSet<>();current.lines().forEach(line->known.add(line.get("id")));
        Set<String> retained=new HashSet<>();
        List<BigDecimal> quantities=new ArrayList<>();
        for(var line:request.lines()) {
            if(line==null || line.materialCode()==null || line.materialCode().isBlank() || line.materialCode().length()>4000) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","请选择物料");
            if(line.id()!=null && (!known.contains(line.id()) || !retained.add(line.id()))) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","配方记录无效");
            quantities.add(CatalogAdministrationService.parseDecimal(line.quantity(), "用量", false));
        }
        try {
            for(String id:known) if(!retained.contains(id)) jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code=? AND id::text=?",code,id);
            for(int i=0;i<request.lines().size();i++) {
                var line=request.lines().get(i);
                if(line.id()==null) jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES (?,?,?)",code,line.materialCode(),quantities.get(i));
                else jdbc.update("UPDATE catalog_recipe_lines SET material_code=?,quantity=? WHERE product_code=? AND id::text=?",line.materialCode(),quantities.get(i),code,line.id());
            }
        } catch(DataIntegrityViolationException ex) {throw error(HttpStatus.CONFLICT,"CATALOG_CONFLICT","物料不存在或配方用量无效，请核对后保存");}
    }
}
