package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ScrapRecordService {
    private static final int PAGE_SIZE = 10;
    private static final int MAX_STORE_NAME_LENGTH = 46;
    private static final String COLUMNS = """
        id, name, version, saved_at, start_date, end_date, order_count, line_count,
        ARRAY(
            SELECT DISTINCT entry->'info'->>'billDate'
            FROM jsonb_array_elements(snapshot->'sources') AS source(entry)
            ORDER BY 1 DESC
        ) AS bill_dates
        """;
    private final JdbcTemplate jdbc;
    private final ManyibaoAccountMapper accounts;
    private final JsonMapper json;

    public ScrapRecordService(JdbcTemplate jdbc, ManyibaoAccountMapper accounts, JsonMapper json) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.json = json;
    }

    /** 锁定账号再保存结果快照。审核中明细仅供实时查看，含审核中单据时不保存。 */
    @Transactional
    public Long save(ManyibaoAccount account, ScrapModels.Summary summary) {
        DemandService.unchanged(account, accounts.lock(account.ownerId(), account.id()));
        if (summary.sources().stream().anyMatch(source -> source.info().awaitingAmounts())) return null;
        var dates = summary.sources().stream().map(source -> source.info().billDate()).sorted().toList();
        LocalDate start = dates.getFirst(), end = dates.getLast();
        String range = start.equals(end) ? start.toString() : start + " 至 " + end;
        String store = account.remark() == null || account.remark().isBlank()
                ? summary.sources().getFirst().info().storeName() : account.remark();
        var storeName = store.replaceAll("\\p{Cntrl}", " ").strip().codePoints().limit(MAX_STORE_NAME_LENGTH).toArray();
        String name = new String(storeName, 0, storeName.length) + " " + range + " 报废";
        return jdbc.queryForObject("""
            INSERT INTO scrap_records(owner_id, account_id, name, start_date, end_date, order_count, line_count, snapshot)
            VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
            RETURNING id
            """, Long.class, account.ownerId(), account.id(), name, start, end, summary.billCount(), summary.lineCount(),
                json.writeValueAsString(summary));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ScrapModels.SavedRecord> list(long owner, long account, int page) {
        if (accounts.find(owner, account) == null) throw missing();
        long total = jdbc.queryForObject("SELECT count(*) FROM scrap_records WHERE owner_id=? AND account_id=?",
                Long.class, owner, account);
        if (total == 0) return new PageView<>(List.of(), 0, page, PAGE_SIZE);
        var items = jdbc.query("SELECT " + COLUMNS
                + "FROM scrap_records WHERE owner_id=? AND account_id=? ORDER BY id DESC LIMIT ? OFFSET ?",
                this::record, owner, account, PAGE_SIZE, (long) (page - 1) * PAGE_SIZE);
        return new PageView<>(items, total, page, PAGE_SIZE);
    }

    public ScrapModels.Summary get(long owner, long account, long id) {
        var rows = jdbc.query("SELECT snapshot FROM scrap_records WHERE owner_id=? AND account_id=? AND id=?",
                (rs, row) -> rs.getString("snapshot"), owner, account, id);
        if (rows.isEmpty()) throw missing();
        return json.readValue(rows.getFirst(), ScrapModels.Summary.class);
    }

    /** 仅按打开编辑器时的版本重命名，避免多标签页互相覆盖。 */
    @Transactional
    public ScrapModels.SavedRecord rename(long owner, long account, long id, RenameDemandRecordRequest request) {
        var rows = jdbc.query("""
            WITH renamed AS (
                UPDATE scrap_records SET name=?, version=version+1
                WHERE owner_id=? AND account_id=? AND id=? AND version=?
                RETURNING *
            )
            SELECT %s FROM renamed
            """.formatted(COLUMNS), this::record, request.name().strip(), owner, account, id, request.version());
        if (!rows.isEmpty()) return rows.getFirst();
        var exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM scrap_records WHERE owner_id=? AND account_id=? AND id=?)",
                Boolean.class, owner, account, id);
        if (!Boolean.TRUE.equals(exists)) throw missing();
        throw new ApiException(HttpStatus.CONFLICT, "SCRAP_RECORD_CONFLICT", "记录名称已在其他页面更新，请刷新后再重命名");
    }

    public void delete(long owner, long account, long id) {
        if (jdbc.update("DELETE FROM scrap_records WHERE owner_id=? AND account_id=? AND id=?", owner, account, id) == 0) {
            throw missing();
        }
    }

    private ScrapModels.SavedRecord record(ResultSet rs, int row) throws SQLException {
        return new ScrapModels.SavedRecord(rs.getLong("id"), rs.getString("name"), rs.getLong("version"),
                rs.getObject("saved_at", OffsetDateTime.class), rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getInt("order_count"), rs.getInt("line_count"),
                List.of((String[]) rs.getArray("bill_dates").getArray()));
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "SCRAP_RECORD_NOT_FOUND", "满意堡账号或报废记录不存在");
    }
}
