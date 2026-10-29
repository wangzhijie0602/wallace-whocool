package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 只使用服务端已校验的明细物料ID匹配，不将配送编码或明细行ID当作物料ID。 */
@Service
public class DemandSupplierService {
    private final JdbcTemplate jdbc;
    private final ManyibaoAccountMapper accounts;
    public DemandSupplierService(JdbcTemplate jdbc,ManyibaoAccountMapper accounts) {this.jdbc=jdbc;this.accounts=accounts;}
    private record Candidate(DemandModels.Line line,DemandModels.Delivery info) {}
    @Transactional
    public void stage(ManyibaoAccount account,List<DemandModels.Source> sources) {
        var candidates=new TreeMap<String,Candidate>();
        sources.stream().sorted(Comparator.comparing((DemandModels.Source source)->source.info().deliverDate()).reversed()
                .thenComparing(source->source.info().id())).forEach(source->{
            for(var line:source.lines()) if(!line.materialId().isBlank() && !line.materialId().equals("0"))
                candidates.putIfAbsent(line.materialId(),new Candidate(line,source.info()));
        });
        if(candidates.isEmpty())return;
        DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
        jdbc.execute("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE");
        for(var entry:candidates.entrySet()) {
            var line=entry.getValue().line();var info=entry.getValue().info();
            String supplier=line.supplierName().isBlank()?info.supplierName():line.supplierName();
            jdbc.update("""
                INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields,source_json)
                SELECT 'catalog_supplier_materials',jsonb_build_object('manyibao_material_id',CAST(? AS text)),
                    jsonb_build_object('manyibao_material_id',CAST(? AS text),'material_name',CAST(? AS text),
                      'supplier_name',NULLIF(CAST(? AS text),''),'contact_phone',NULL,'storage_condition',NULL),
                    '["contact_phone","storage_condition"]'::jsonb,
                    jsonb_build_object('type','demand_supplier','storeName',CAST(? AS text),'date',CAST(? AS text),'billNo',CAST(? AS text))
                WHERE NOT EXISTS(SELECT 1 FROM catalog_supplier_materials WHERE manyibao_material_id=?)
                  AND NOT EXISTS(SELECT 1 FROM catalog_pending_items WHERE target_table='catalog_supplier_materials' AND data->>'manyibao_material_id'=?)
                ON CONFLICT(target_table,record_key) DO NOTHING
                """,entry.getKey(),entry.getKey(),line.name(),supplier,info.storeName(),info.deliverDate().toString(),info.billNo(),entry.getKey(),entry.getKey());
        }
    }
}
