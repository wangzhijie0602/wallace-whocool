-- 仅补齐待完善配送资料中尚为空、且已知物料标准单位的换算单位。
-- 保留实际配送单位、换算系数和人工已填内容，原有正式规格不改动。
UPDATE catalog_pending_items p
SET data=jsonb_set(p.data,'{conversion_unit}',to_jsonb(btrim(m.standard_unit))),
    missing_fields=p.missing_fields-'conversion_unit',updated_at=CURRENT_TIMESTAMP
FROM catalog_materials m
WHERE p.target_table='catalog_delivery_options'
    AND p.missing_fields @> '["conversion_unit"]'::jsonb
    AND p.data->>'material_code'=m.code
    AND NULLIF(btrim(p.data->>'conversion_unit'),'') IS NULL
    AND NULLIF(btrim(m.standard_unit),'') IS NOT NULL;
