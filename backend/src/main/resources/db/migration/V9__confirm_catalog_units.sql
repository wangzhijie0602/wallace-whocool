-- 用户已确认的四处单位修正；保留 Excel 原始快照，删除对应已处理检查。
DO $$
DECLARE
    batch BIGINT;
BEGIN
    SELECT id INTO STRICT batch FROM catalog_imports
    WHERE source_sha256 = '63e52572b168c30dbd8c57ee42f9d4708a0e2dc5eb2114d490e5ba3e6f78d4fe';

    -- 若记录已被人工改成其他内容，停止迁移，避免覆盖较新的修订。
    IF NOT EXISTS (SELECT 1 FROM catalog_delivery_options WHERE import_id=batch AND source_row=13
        AND material_code='12017' AND delivery_code='124007' AND inventory_unit='块' AND conversion_unit IN ('个','块'))
       OR NOT EXISTS (SELECT 1 FROM catalog_delivery_options WHERE import_id=batch AND source_row=37
        AND material_code='23021' AND delivery_code='232082' AND inventory_unit='套' AND conversion_unit IN ('个','套'))
       OR NOT EXISTS (SELECT 1 FROM catalog_delivery_options WHERE import_id=batch AND source_row=50
        AND material_code='24001' AND delivery_code='241011' AND inventory_unit='个' AND conversion_unit IN ('条','个'))
       OR NOT EXISTS (SELECT 1 FROM catalog_materials WHERE import_id=batch AND code='13143' AND standard_unit IN ('个','片'))
       OR NOT EXISTS (SELECT 1 FROM catalog_delivery_options WHERE import_id=batch AND source_row=97
        AND material_code='13143' AND delivery_code='132070' AND inventory_unit='片' AND conversion_unit='片') THEN
        RAISE EXCEPTION 'Catalog unit confirmation target has changed; review the current records before applying';
    END IF;

    UPDATE catalog_delivery_options SET conversion_unit='块'
    WHERE import_id=batch AND source_row=13 AND material_code='12017' AND delivery_code='124007';
    UPDATE catalog_delivery_options SET inventory_unit='套', conversion_unit='套'
    WHERE import_id=batch AND source_row=37 AND material_code='23021' AND delivery_code='232082';
    UPDATE catalog_delivery_options SET conversion_unit='个'
    WHERE import_id=batch AND source_row=50 AND material_code='24001' AND delivery_code='241011';
    UPDATE catalog_materials SET standard_unit='片' WHERE import_id=batch AND code='13143';

    DELETE FROM catalog_import_issues
    WHERE import_id=batch AND sheet_name='配送表' AND issue_code='UNIT_MISMATCH'
      AND source_row IN (13,37,50,97);
END;
$$;
