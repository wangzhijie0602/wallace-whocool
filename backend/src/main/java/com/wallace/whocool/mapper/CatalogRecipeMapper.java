package com.wallace.whocool.mapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CatalogRecipeMapper {
    List<String> lockProducts(@Param("codes") List<String> codes);

    long count(@Param("pattern") String pattern);

    List<Map<String, String>> list(
            @Param("pattern") String pattern,
            @Param("size") int size,
            @Param("offset") long offset);

    List<Map<String, String>> choices(@Param("kind") String kind, @Param("pattern") String pattern);

    @Select("SELECT name,recipe_version FROM catalog_product_recipes WHERE code=#{code}")
    Map<String, String> product(@Param("code") String code);

    @Select("""
        SELECT id::text, material_code AS "materialCode", material_name AS "materialName", quantity::text, unit
        FROM catalog_recipe_details WHERE product_code=#{code} ORDER BY id
        """)
    List<Map<String, String>> lines(@Param("code") String code);

    @Delete("DELETE FROM catalog_recipe_lines WHERE product_code=#{code} AND id::text=#{id}")
    int deleteLine(@Param("code") String code, @Param("id") String id);

    @Insert("""
        INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES (#{code},#{material},#{quantity})
        """)
    int addLine(@Param("code") String code, @Param("material") String material, @Param("quantity") BigDecimal quantity);

    @Update("""
        UPDATE catalog_recipe_lines
        SET material_code=#{material},quantity=#{quantity}
        WHERE product_code=#{code} AND id::text=#{id}
        """)
    int updateLine(
            @Param("material") String material,
            @Param("quantity") BigDecimal quantity,
            @Param("code") String code,
            @Param("id") String id);
}
