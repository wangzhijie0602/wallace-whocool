package com.wallace.whocool.mapper;

import com.wallace.whocool.service.MaterialPriceService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MaterialPriceMapper {
    record Unit(String code, String unit) { }

    @Select("SELECT code,standard_unit,unit_price FROM catalog_materials WHERE unit_price IS NOT NULL")
    List<MaterialPriceService.Price> prices();

    @Select("SELECT code,standard_unit FROM catalog_materials WHERE NULLIF(TRIM(standard_unit),'') IS NOT NULL")
    List<Unit> units();

    @Update("""
        <script>
        UPDATE catalog_materials SET unit_price=#{value},unit_price_date=#{day},unit_price_observed_at=#{observedAt}
        <if test="_databaseId == 'mysql'">, row_version = row_version + 1</if>
        WHERE code=#{code} AND standard_unit=#{unit} AND (unit_price IS NULL OR unit_price_date IS NULL
            OR (unit_price_date,unit_price_observed_at) &lt; (#{day},#{observedAt}))
        </script>
        """)
    int updatePrice(
            @Param("value") BigDecimal value,
            @Param("day") LocalDate day,
            @Param("observedAt") OffsetDateTime observedAt,
            @Param("code") String code,
            @Param("unit") String unit);
}
