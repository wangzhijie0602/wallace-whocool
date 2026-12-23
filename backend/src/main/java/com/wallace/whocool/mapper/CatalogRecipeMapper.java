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

    /** 只匹配自动状态的商品，已下架、无需记录和分类直计商品均排除。 */
    @Select("""
        SELECT code, name, recipe_version AS version FROM catalog_product_recipes
        WHERE status_override IS NULL AND recipe_status='RECORDED' AND recipe_line_count BETWEEN 1 AND 500
          AND NOT EXISTS (SELECT 1 FROM catalog_recipe_lines r WHERE r.product_code=code AND r.quantity <= 0)
        """)
    List<Map<String, String>> recipeSources();

    /** 目标必须仍然没有配方，版本包含商品自身的变动。 */
    @Select("""
        SELECT name, recipe_version AS version FROM catalog_product_recipes
        WHERE code=#{code} AND status_override IS NULL AND recipe_line_count=0
        """)
    Map<String, String> missingRecipe(@Param("code") String code);

    /** 先按商品编码锁定两份配方，再按物料编码锁定单位，避免复核后保存到已换单位的物料。 */
    @Select("""
        SELECT m.code FROM catalog_materials m
        JOIN catalog_recipe_lines r ON r.material_code=m.code
        WHERE r.product_code=#{source} ORDER BY m.code FOR SHARE OF m
        """)
    List<String> lockRecipeMaterials(@Param("source") String source);

    @Select("SELECT name,recipe_version FROM catalog_product_recipes WHERE code=#{code}")
    Map<String, String> product(@Param("code") String code);

    /** 固定精度的小数须去除末尾补零，避免回填后超出表单允许的八位小数。 */
    @Select("""
        <script>
        SELECT CONCAT('', id) AS id, material_code AS "materialCode", material_name AS "materialName",
               <choose>
                   <when test="_databaseId == 'mysql'">
                       TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(quantity AS CHAR)))
                   </when>
                   <otherwise>quantity::text</otherwise>
               </choose> AS quantity, unit
        FROM catalog_recipe_details WHERE product_code=#{code} ORDER BY catalog_recipe_details.id
        </script>
        """)
    List<Map<String, String>> lines(@Param("code") String code);

    @Delete("DELETE FROM catalog_recipe_lines WHERE product_code=#{code} AND CONCAT('', id)=#{id}")
    int deleteLine(@Param("code") String code, @Param("id") String id);

    @Insert("""
        INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES (#{code},#{material},#{quantity})
        """)
    int addLine(@Param("code") String code, @Param("material") String material, @Param("quantity") BigDecimal quantity);

    @Update("""
        <script>
        UPDATE catalog_recipe_lines
        SET material_code=#{material},quantity=#{quantity}
        <if test="_databaseId == 'mysql'">, row_version = row_version + 1</if>
        WHERE product_code=#{code} AND CONCAT('', id)=#{id}
        </script>
        """)
    int updateLine(
            @Param("material") String material,
            @Param("quantity") BigDecimal quantity,
            @Param("code") String code,
            @Param("id") String id);
}
