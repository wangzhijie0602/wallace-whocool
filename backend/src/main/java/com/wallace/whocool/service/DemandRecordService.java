package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DemandRecordService {
    private static final int PAGE_SIZE = 10;
    private static final int MAX_STORE_NAME_LENGTH = 46;
    private static final String RECORD_COLUMNS = """
        id, name, version, saved_at, start_date, end_date, order_count, line_count,
        ARRAY(
            SELECT DISTINCT entry->'info'->>'deliverDate'
            FROM jsonb_array_elements(snapshot->'summary'->'sources') AS source(entry)
            ORDER BY 1 DESC
        ) AS delivery_dates
        """;
    private final JdbcTemplate jdbc;
    private final ManyibaoAccountMapper accounts;
    private final InventoryMapper inventory;
    private final JsonMapper json;

    public DemandRecordService(JdbcTemplate jdbc, ManyibaoAccountMapper accounts, InventoryMapper inventory, JsonMapper json) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.inventory = inventory;
        this.json = json;
    }

    /** 按实际配送日期和门店显示名生成默认名称，保存汇总及台账快照。 */
    long save(ManyibaoAccount account, DemandModels.Snapshot snapshot) {
        var summary = snapshot.summary();
        var dates = summary.sources().stream().map(source -> source.info().deliverDate()).sorted().toList();
        var firstDate = dates.getFirst();
        var lastDate = dates.getLast();
        String range = firstDate.equals(lastDate) ? firstDate.toString() : firstDate + " 至 " + lastDate;
        String name = storeName(account, summary.sources().getFirst().info().storeName()) + " " + range + " 要货";
        return jdbc.queryForObject("""
            INSERT INTO demand_records(owner_id, account_id, start_date, end_date, name, order_count, line_count, snapshot)
            VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
            RETURNING id
            """, Long.class, account.ownerId(), account.id(), firstDate, lastDate, name,
            summary.orderCount(), summary.lineCount(), json.writeValueAsString(snapshot));
    }

    private String storeName(ManyibaoAccount account, String deliveryStoreName) {
        var stores = inventory.stores(account.ownerId(), List.of(account.id()));
        String inventoryStoreName = stores.isEmpty() ? null : stores.getFirst().storeName();
        String name = Stream.of(inventoryStoreName, account.remark(), deliveryStoreName, account.username())
            .filter(Objects::nonNull)
            .map(value -> value.replaceAll("\\p{Cntrl}", " ").strip())
            .filter(value -> !value.isEmpty())
            .findFirst().orElse("门店");
        var prefix = name.codePoints().limit(MAX_STORE_NAME_LENGTH).toArray();
        return new String(prefix, 0, prefix.length);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<DemandModels.SavedRecord> list(long owner, long account, int page) {
        requireAccount(owner, account);
        long total = jdbc.queryForObject(
            "SELECT count(*) FROM demand_records WHERE owner_id=? AND account_id=?", Long.class, owner, account);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, PAGE_SIZE);
        }
        var rows = jdbc.query("SELECT " + RECORD_COLUMNS
            + "FROM demand_records WHERE owner_id=? AND account_id=? ORDER BY id DESC LIMIT ? OFFSET ?",
            this::savedRecord, owner, account, PAGE_SIZE, (long) (page - 1) * PAGE_SIZE);
        return new PageView<>(rows, total, page, PAGE_SIZE);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DemandModels.Snapshot get(long owner, long account, long id) {
        requireAccount(owner, account);
        var rows = jdbc.query("SELECT snapshot FROM demand_records WHERE owner_id=? AND account_id=? AND id=?",
            (rs, row) -> rs.getString("snapshot"), owner, account, id);
        if (rows.isEmpty()) throw DemandService.missing();
        return json.readValue(rows.getFirst(), DemandModels.Snapshot.class);
    }

    /** 按当前版本更新名称，只在凭证匹配时提交，保留历史快照内容。 */
    @Transactional
    public DemandModels.SavedRecord rename(long owner, long account, long id, RenameDemandRecordRequest request) {
        var rows = jdbc.query("""
            WITH renamed AS (
                UPDATE demand_records SET name=?, version=version+1
                WHERE owner_id=? AND account_id=? AND id=? AND version=?
                RETURNING id, name, version, saved_at, start_date, end_date, order_count, line_count, snapshot
            )
            SELECT %s FROM renamed
            """.formatted(RECORD_COLUMNS), this::savedRecord, request.name().strip(), owner, account, id, request.version());
        if (!rows.isEmpty()) return rows.getFirst();
        var exists = jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM demand_records WHERE owner_id=? AND account_id=? AND id=?)
            """, Boolean.class, owner, account, id);
        if (!Boolean.TRUE.equals(exists)) throw DemandService.missing();
        throw new ApiException(HttpStatus.CONFLICT, "DEMAND_RECORD_CONFLICT", "记录名称已在其他页面更新，请刷新后再重命名");
    }

    private DemandModels.SavedRecord savedRecord(ResultSet rs, int row) throws SQLException {
        return new DemandModels.SavedRecord(rs.getLong("id"), rs.getString("name"), rs.getLong("version"),
            rs.getObject("saved_at", OffsetDateTime.class), rs.getObject("start_date", LocalDate.class),
            rs.getObject("end_date", LocalDate.class), rs.getInt("order_count"), rs.getInt("line_count"),
            List.of((String[]) rs.getArray("delivery_dates").getArray()));
    }

    public void delete(long owner, long account, long id) {
        int deleted = jdbc.update("DELETE FROM demand_records WHERE owner_id=? AND account_id=? AND id=?",
            owner, account, id);
        if (deleted == 0) throw DemandService.missing();
    }

    private void requireAccount(long owner, long account) {
        if (accounts.find(owner, account) == null) throw DemandService.missing();
    }
}
