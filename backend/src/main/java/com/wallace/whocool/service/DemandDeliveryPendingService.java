package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandDeliveryPendingService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    public DemandDeliveryPendingService(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    /** 按货单上的配送编码和单位暂存待核对规格，已有草稿和正式规格优先。 */
    public DemandReportService.Result stage(DemandModels.Summary summary) {
        var candidates = new TreeMap<String, DemandModels.Goods>();
        for (var row : summary.goods()) {
            String status = row.mapping().status();
            // 实际配送单位是必填业务键，缺失时保留汇总提示，避免创建无法补齐的草稿。
            if (!row.unit().isBlank() && (status.equals("配送编码未匹配") || status.startsWith("配送单位不一致："))) {
                candidates.putIfAbsent(row.code() + "\u0000" + row.unit(), row);
            }
        }
        if (candidates.isEmpty()) {
            return new DemandReportService.Result(0, 0);
        }

        return transactions.execute(status -> {
            jdbc.execute("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE");
            int added = 0;
            for (var row : candidates.values()) {
                // 在锁内复查当前资料。只有该编码已有规格一致指向同一个物料时才预填。
                added += jdbc.update("""
                    INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields)
                    SELECT 'catalog_delivery_options',
                        jsonb_build_object('delivery_code',item.code,'delivery_unit',item.unit),
                        jsonb_build_object('delivery_code',item.code,'delivery_name',item.name,
                            'specification',item.specification,'delivery_unit',item.unit,
                            'material_code',material.code,'conversion_factor',NULL,
                            'conversion_unit',NULLIF(btrim(material.standard_unit),'')),
                        CASE WHEN material.code IS NULL
                                 THEN '["material_code","conversion_factor","conversion_unit"]'::jsonb
                             WHEN NULLIF(btrim(material.standard_unit),'') IS NULL
                                 THEN '["conversion_factor","conversion_unit"]'::jsonb
                             ELSE '["conversion_factor"]'::jsonb END
                    FROM (VALUES (CAST(? AS text),CAST(? AS text),CAST(? AS text),CAST(? AS text)))
                        AS item(code,name,specification,unit)
                    LEFT JOIN LATERAL (
                        SELECT min(material_code) AS material_code
                        FROM catalog_delivery_options WHERE delivery_code=item.code
                        HAVING count(DISTINCT material_code)=1
                    ) AS mapped ON true
                    LEFT JOIN catalog_materials material ON material.code=mapped.material_code
                    WHERE NOT EXISTS(SELECT 1 FROM catalog_delivery_options existing
                            WHERE existing.delivery_code=item.code AND existing.delivery_unit=item.unit)
                        AND NOT EXISTS(SELECT 1 FROM catalog_pending_items p
                            WHERE p.target_table='catalog_delivery_options'
                            AND p.data->>'delivery_code'=item.code AND p.data->>'delivery_unit'=item.unit)
                    ON CONFLICT(target_table,record_key) DO NOTHING
                    """, row.code(), row.name(), row.specification(), row.unit());
            }
            return new DemandReportService.Result(added, candidates.size() - added);
        });
    }
}
