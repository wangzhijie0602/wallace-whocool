package com.wallace.whocool.mapper;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 只读本人门店的历史样本，状态写入按门店串行并校验版本。 */
@Mapper
public interface OperatingAlertMapper {
    record Period(String id, LocalDate startDate, LocalDate endDate) { }
    record Row(UUID id, String module, String itemKey, String state, LocalDate firstDay, LocalDate lastDay,
               String direction, String evidence, long version) { }

    /** 取最近一份已结束的期间及最多四份等长、不重叠的前期。 */
    default List<Period> periods(long owner, long account, String module, LocalDate today) {
        // 每步只查一条，避免 MySQL 递归成员中通过子查询再次引用递归表。
        var result = new ArrayList<Period>();
        Long span = null;
        LocalDate before = today;
        while (result.size() < 5) {
            var period = previous(owner, account, module, before, span);
            if (period == null) break;
            result.add(period);
            before = period.startDate();
            span = ChronoUnit.DAYS.between(before, period.endDate());
        }
        return result;
    }

    /** 严格早于上期开始日；首次查询不限定跨度，单日跨度为零。 */
    Period previous(@Param("owner") long owner, @Param("account") long account, @Param("module") String module,
            @Param("before") LocalDate before, @Param("span") Long span);

    /** 每个来源盘点月仅保留日期最新、最后更新的一份台账。 */
    @Select(databaseId = "mysql", value = """
            SELECT id, inventory_date AS start_date, inventory_date AS end_date FROM (
                SELECT id, inventory_date, ROW_NUMBER() OVER (PARTITION BY EXTRACT(YEAR_MONTH FROM inventory_date)
                    ORDER BY inventory_date DESC, updated_at DESC, id DESC) AS position_in_month
                FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account} AND inventory_date < #{today}
                  AND source_store_id = (
                      SELECT source_store_id FROM inventory_ledgers
                      WHERE owner_id=#{owner} AND account_id=#{account} AND inventory_date < #{today}
                      ORDER BY inventory_date DESC, updated_at DESC, id DESC LIMIT 1
                  )
            ) ranked WHERE position_in_month=1 ORDER BY inventory_date DESC LIMIT 5
            """)
    @Select("""
            SELECT DISTINCT ON (date_trunc('month', inventory_date::timestamp)) id,
                   inventory_date AS start_date, inventory_date AS end_date
            FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account} AND inventory_date < #{today}
              AND source_store_id = (
                  SELECT source_store_id FROM inventory_ledgers
                  WHERE owner_id=#{owner} AND account_id=#{account} AND inventory_date < #{today}
                  ORDER BY inventory_date DESC, updated_at DESC, id DESC LIMIT 1
              )
            ORDER BY date_trunc('month', inventory_date::timestamp) DESC, inventory_date DESC, updated_at DESC, id DESC LIMIT 5
            """)
    List<Period> ledgers(@Param("owner") long owner, @Param("account") long account, @Param("today") LocalDate today);

    String SELECT = """
            SELECT id,module,item_key,state,first_day,last_day,direction,evidence,version
            FROM ai_operating_alerts WHERE owner_id=#{owner} AND account_id=#{account}
            """;

    @Select(SELECT + " AND module=#{module}")
    List<Row> list(@Param("owner") long owner, @Param("account") long account, @Param("module") String module);

    @Select(SELECT + " AND id=#{id}")
    Row find(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    @Insert(databaseId = "mysql", value = """
            INSERT INTO ai_operating_alerts(id,owner_id,account_id,module,item_key,state,first_day,last_day,direction,evidence)
            VALUES (#{row.id},#{owner},#{account},#{row.module},#{row.itemKey},#{row.state},#{row.firstDay},
                    #{row.lastDay},#{row.direction},CAST(#{row.evidence} AS JSON))
            """)
    @Insert("""
            INSERT INTO ai_operating_alerts(id,owner_id,account_id,module,item_key,state,first_day,last_day,direction,evidence)
            VALUES (#{row.id},#{owner},#{account},#{row.module},#{row.itemKey},#{row.state},#{row.firstDay},
                    #{row.lastDay},#{row.direction},CAST(#{row.evidence} AS jsonb))
            """)
    void insert(@Param("owner") long owner, @Param("account") long account, @Param("row") Row row);

    /** 版本不一致时不覆盖另一窗口的误报操作。 */
    @Update(databaseId = "mysql", value = """
            UPDATE ai_operating_alerts SET state=#{row.state},first_day=#{row.firstDay},last_day=#{row.lastDay},
                direction=#{row.direction},evidence=CAST(#{row.evidence} AS JSON),version=version+1
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{row.id} AND version=#{previous}
            """)
    @Update("""
            UPDATE ai_operating_alerts SET state=#{row.state},first_day=#{row.firstDay},last_day=#{row.lastDay},
                direction=#{row.direction},evidence=CAST(#{row.evidence} AS jsonb),version=version+1
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{row.id} AND version=#{previous}
            """)
    int change(@Param("owner") long owner, @Param("account") long account, @Param("row") Row row,
            @Param("previous") long previous);
}
