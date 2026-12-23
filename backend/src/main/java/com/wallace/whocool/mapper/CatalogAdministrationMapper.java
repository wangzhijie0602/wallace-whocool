package com.wallace.whocool.mapper;

import com.wallace.whocool.service.CatalogTables;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface CatalogAdministrationMapper {
    long count(
            @Param("table") CatalogTables.Table table,
            @Param("pattern") String pattern,
            @Param("status") String status);

    List<Map<String, String>> list(
            @Param("table") CatalogTables.Table table,
            @Param("pattern") String pattern,
            @Param("status") String status,
            @Param("size") int size,
            @Param("offset") long offset);

    int create(@Param("table") CatalogTables.Table table, @Param("values") Map<String, Object> values);

    int update(
            @Param("table") CatalogTables.Table table,
            @Param("values") Map<String, Object> values,
            @Param("keys") Map<String, String> keys,
            @Param("version") String version);

    int delete(
            @Param("table") CatalogTables.Table table,
            @Param("keys") Map<String, String> keys,
            @Param("version") String version);

    @Select("SELECT product_code FROM catalog_recipe_lines WHERE CONCAT('', id)=#{id}")
    List<String> productCodes(@Param("id") String id);
}
