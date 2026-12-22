package com.wallace.whocool.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DemandLedgerMapper {
    record Supplier(String key, String name, String supplier, String phone, String storage) { }
    record Alias(String material, String code) { }
    record Option(String code, String unit, String name) { }

    @Select("""
        SELECT manyibao_material_id AS lookup_key,material_name,supplier_name,contact_phone,storage_condition
        FROM catalog_supplier_materials
        """)
    List<Supplier> legacy();

    @Select("""
        SELECT delivery_code AS lookup_key,material_name,supplier_name,contact_phone,storage_condition
        FROM catalog_delivery_suppliers
        """)
    List<Supplier> delivery();

    @Select("SELECT manyibao_material_id,delivery_code FROM catalog_delivery_supplier_aliases")
    List<Alias> aliases();

    @Select("""
        SELECT delivery_code,delivery_unit,delivery_name
        FROM catalog_delivery_options
        ORDER BY delivery_unit IS NULL, delivery_unit, id
        """)
    List<Option> options();
}
