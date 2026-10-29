package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandReportService {
    private final DemandSummaryService summaries;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    public DemandReportService(DemandSummaryService summaries, JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.summaries=summaries; this.jdbc=jdbc; this.transactions=transactions;
    }
    public record Result(int reportedCount, int existingCount) {}
    public Result report(long owner, long account, List<String> ids) {
        // 从有归属校验的货单重建资料，不接受浏览器提交的货物名称或换算关系。
        var summary=summaries.summarize(owner,account,ids);
        var candidates=new TreeMap<String,DemandModels.Goods>();
        for(var row:summary.goods()) {
            if(row.mapping().status().equals("配送编码未匹配")) candidates.putIfAbsent(row.code()+"\u0000"+row.unit(),row);
            else if(row.mapping().status().startsWith("配送单位不一致：")) candidates.putIfAbsent(row.code()+"\u0000"+row.unit(),row);
        }
        return transactions.execute(status -> {
            jdbc.execute("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE");
            int added=0;
            for(var row:candidates.values()) {
                if(row.mapping().status().startsWith("配送单位不一致：")) {
                    added+=jdbc.update("""
                        INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields,action,base_version)
                        SELECT 'catalog_delivery_options',jsonb_build_object('delivery_code',d.delivery_code,'delivery_unit',CAST(? AS text)),
                            jsonb_build_object('delivery_code',d.delivery_code,'delivery_name',CAST(? AS text),
                                'specification',CAST(? AS text),'delivery_unit',CAST(? AS text),
                                'material_code',d.material_code,'conversion_factor',NULL,'conversion_unit',NULLIF(btrim(m.standard_unit),'')),
                            CASE WHEN NULLIF(btrim(m.standard_unit),'') IS NULL THEN '["conversion_factor","conversion_unit"]'::jsonb ELSE '["conversion_factor"]'::jsonb END,'create',NULL
                        FROM catalog_delivery_options d JOIN catalog_materials m ON m.code=d.material_code WHERE d.delivery_code=?
                            AND NOT EXISTS(SELECT 1 FROM catalog_delivery_options existing WHERE existing.delivery_code=d.delivery_code AND existing.delivery_unit IS NOT DISTINCT FROM CAST(? AS text))
                            AND NOT EXISTS(SELECT 1 FROM catalog_pending_items p WHERE p.target_table='catalog_delivery_options' AND p.data->>'delivery_code'=d.delivery_code AND p.data->>'delivery_unit' IS NOT DISTINCT FROM CAST(? AS text))
                        ORDER BY d.delivery_unit NULLS FIRST LIMIT 1
                        ON CONFLICT(target_table,record_key) DO NOTHING
                        """,row.unit(),row.name(),row.specification(),row.unit(),row.code(),row.unit(),row.unit());
                    continue;
                }
                added+=jdbc.update("""
                    INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields)
                    SELECT 'catalog_delivery_options',jsonb_build_object('delivery_code',CAST(? AS text),'delivery_unit',CAST(? AS text)),
                        jsonb_build_object('delivery_code',CAST(? AS text),'delivery_name',CAST(? AS text),
                            'specification',CAST(? AS text),'delivery_unit',CAST(? AS text),
                            'material_code',NULL,'conversion_factor',NULL,'conversion_unit',NULL),
                        '["material_code","conversion_factor","conversion_unit"]'::jsonb
                    WHERE NOT EXISTS(SELECT 1 FROM catalog_delivery_options WHERE delivery_code=? AND delivery_unit IS NOT DISTINCT FROM CAST(? AS text))
                        AND NOT EXISTS(SELECT 1 FROM catalog_pending_items p WHERE p.target_table='catalog_delivery_options' AND p.data->>'delivery_code'=CAST(? AS text) AND p.data->>'delivery_unit' IS NOT DISTINCT FROM CAST(? AS text))
                    ON CONFLICT(target_table,record_key) DO NOTHING
                    """,row.code(),row.unit(),row.code(),row.name(),row.specification(),row.unit(),row.code(),row.unit(),row.code(),row.unit());
            }
            return new Result(added,candidates.size()-added);
        });
    }
}
