package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import com.wallace.whocool.mapper.CatalogRecipeMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogRecipeService {
    public record LineInput(String id,String materialCode,String quantity) {}
    public record Save(String version,List<LineInput> lines) {}
    public record Snapshot(String productCode,String productName,String version,List<Map<String,String>> lines) {}
    private final CatalogRecipeMapper mapper;
    private final AccountAuthorization authorization;
    public CatalogRecipeService(CatalogRecipeMapper mapper,AccountAuthorization authorization) {this.mapper=mapper;this.authorization=authorization;}
    private void admin(long actor) {
        authorization.requireAuthority(actor, "catalog:manage");
    }
    static ApiException error(HttpStatus status,String code,String message) {return new ApiException(status,code,message);}
    /** 跨商品移动配方行时按数据库编码顺序加锁，与整份保存使用同一个锁。 */
    void lockProducts(Collection<String> codes) {
        var uniqueCodes = codes.stream().filter(Objects::nonNull).distinct().toList();
        if (!uniqueCodes.isEmpty()) {
            mapper.lockProducts(uniqueCodes);
        }
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public CatalogAdministrationService.Page list(long actor,int page,int size,String query) {
        admin(actor);
        if(page<1 || page>1000000 || size<1 || size>100 || query==null || query.length()>200) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","分页或搜索条件无效");
        String pattern=pattern(query);
        long total=mapper.count(pattern);
        if (total == 0) {
            return new CatalogAdministrationService.Page(List.of(), total, page, size);
        }
        var rows=mapper.list(pattern, size, (long) (page - 1) * size);
        return new CatalogAdministrationService.Page(rows,total,page,size);
    }
    public List<Map<String,String>> choices(long actor,String kind,String query) {
        admin(actor);
        if (!List.of("products","materials").contains(kind) || query==null || query.length()>200) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","查询条件无效");
        return mapper.choices(kind, pattern(query));
    }
    private static String pattern(String query) {return "%"+query.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Snapshot get(long actor,String code) {admin(actor);return snapshot(code);}
    private Snapshot snapshot(String code) {
        var product = mapper.product(code);
        if (product == null) throw error(HttpStatus.NOT_FOUND,"PRODUCT_NOT_FOUND","商品不存在");
        var rows=mapper.lines(code);
        return new Snapshot(code,product.get("name"),product.get("recipe_version"),rows);
    }
    /** 以锁内配方快照校验版本和条目标识，整份保存失败时回滚所有条目。 */
    @Transactional
    public void replace(long actor,String code,Save request) {
        admin(actor);
        if(request==null || request.lines()==null || request.lines().size()>500 || request.version()==null) throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","配方内容无效");
        lockProducts(List.of(code));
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
            for(String id:known) if(!retained.contains(id)) mapper.deleteLine(code, id);
            for(int i=0;i<request.lines().size();i++) {
                var line=request.lines().get(i);
                if(line.id()==null) mapper.addLine(code, line.materialCode(), quantities.get(i));
                else mapper.updateLine(line.materialCode(), quantities.get(i), code, line.id());
            }
        } catch(DataIntegrityViolationException ex) {throw error(HttpStatus.CONFLICT,"CATALOG_CONFLICT","物料不存在或配方用量无效，请核对后保存");}
    }
}
