package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 新货单按配送编码补齐供应商资料，旧货单仍使用服务端已校验的物料 ID。 */
@Service
public class DemandSupplierService {
    private final JdbcTemplate jdbc;
    private final ManyibaoAccountMapper accounts;
    public DemandSupplierService(JdbcTemplate jdbc,ManyibaoAccountMapper accounts) {this.jdbc=jdbc;this.accounts=accounts;}
    private record Candidate(DemandModels.Line line,DemandModels.Delivery info) {}
    @Transactional
    public void stage(ManyibaoAccount account,List<DemandModels.Source> sources) {
        var candidates=new TreeMap<String,Candidate>();
        var deliveryCandidates=new TreeMap<String,Candidate>();
        sources.stream().sorted(Comparator.comparing((DemandModels.Source source)->source.info().deliverDate()).reversed()
                .thenComparing(source->source.info().id())).forEach(source->{
            for (var line : source.lines()) {
                if (source.info().usesDriverDetails()) {
                    deliveryCandidates.putIfAbsent(line.code(),new Candidate(line,source.info()));
                } else if (!line.materialId().isBlank() && !line.materialId().equals("0")) {
                    candidates.putIfAbsent(line.materialId(),new Candidate(line,source.info()));
                }
            }
        });
        if(candidates.isEmpty() && deliveryCandidates.isEmpty())return;
        DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
        jdbc.execute("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE");
        if (!deliveryCandidates.isEmpty()) stageDeliverySuppliers(deliveryCandidates);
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
                  AND NOT EXISTS(SELECT 1 FROM catalog_delivery_supplier_aliases WHERE manyibao_material_id=?)
                  AND NOT EXISTS(SELECT 1 FROM catalog_pending_items WHERE target_table='catalog_supplier_materials' AND data->>'manyibao_material_id'=?)
                ON CONFLICT(target_table,record_key) DO NOTHING
                """,entry.getKey(),entry.getKey(),line.name(),supplier,info.storeName(),info.deliverDate().toString(),info.billNo(),entry.getKey(),entry.getKey(),entry.getKey());
        }
    }

    private void stageDeliverySuppliers(Map<String,Candidate> candidates) {
        var args = candidates.entrySet().stream().map(entry -> {
            var candidate = entry.getValue();
            var info = candidate.info();
            return new Object[]{info.storeName(),info.deliverDate().toString(),info.billNo(),entry.getKey(),candidate.line().name()};
        }).toList();
        jdbc.batchUpdate("""
            INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields,action,base_version,source_json)
            SELECT 'catalog_delivery_suppliers',jsonb_build_object('delivery_code',item.code),
                jsonb_build_object('delivery_code',item.code,'material_name',COALESCE(s.material_name,item.name),
                    'supplier_name',s.supplier_name,'contact_phone',s.contact_phone,'storage_condition',s.storage_condition),
                to_jsonb(missing.fields),
                CASE WHEN s.delivery_code IS NULL THEN 'create' ELSE 'update' END,s.xmin::text,
                jsonb_build_object('type','demand_delivery_supplier','storeName',CAST(? AS text),
                    'date',CAST(? AS text),'billNo',CAST(? AS text))
            FROM (VALUES (CAST(? AS text),CAST(? AS text))) AS item(code,name)
            LEFT JOIN catalog_delivery_suppliers s ON s.delivery_code=item.code
            CROSS JOIN LATERAL (
                SELECT array_remove(ARRAY[
                    CASE WHEN COALESCE(s.supplier_name,'') !~ '[^[:space:]]' THEN 'supplier_name' END,
                    CASE WHEN COALESCE(s.contact_phone,'') !~ '[^[:space:]]' THEN 'contact_phone' END,
                    CASE WHEN COALESCE(s.storage_condition,'') !~ '[^[:space:]]' THEN 'storage_condition' END
                ],NULL) AS fields
            ) missing
            WHERE cardinality(missing.fields)>0
            ON CONFLICT(target_table,record_key) DO NOTHING
            """,args);
    }
}
