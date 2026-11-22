package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScheduleModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ScheduleService {
    private static final int PAGE_SIZE = 8;
    private static final int MAX_PAGE = 1_000_000;
    private static final String COLUMNS = "id,name,version,start_date,end_date,status,employee_count,assigned_days,planned_minutes,created_at,updated_at";
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final ScheduleRules rules;
    public ScheduleService(JdbcTemplate jdbc, JsonMapper json, ScheduleRules rules) { this.jdbc = jdbc; this.json = json; this.rules = rules; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<Summary> list(long owner, int page) {
        if (page < 1 || page > MAX_PAGE) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "排班页码无效");
        long total = jdbc.queryForObject("SELECT count(*) FROM staff_schedules WHERE owner_id=?", Long.class, owner);
        long offset = (long) (page - 1) * PAGE_SIZE;
        if (offset >= total) {
            return new PageView<>(List.of(), total, page, PAGE_SIZE);
        }
        var rows = jdbc.query("SELECT " + COLUMNS
                        + " FROM staff_schedules WHERE owner_id=? ORDER BY updated_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, index) -> summary(rs), owner, PAGE_SIZE, offset);
        return new PageView<>(rows, total, page, PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Detail get(long owner, String id) {
        var rows = jdbc.query("SELECT " + COLUMNS + ",content_json FROM staff_schedules WHERE owner_id=? AND id=?",
                (rs, n) -> new Detail(summary(rs), json.readValue(rs.getString("content_json"), Content.class)), owner, id);
        if (rows.isEmpty()) throw missing();
        return rows.getFirst();
    }

    @Transactional
    public Detail create(long owner, Create body) {
        String name = rules.name(body.name());
        var checked = rules.check(body.startDate(), body.endDate(), body.content() == null ? rules.defaults() : body.content());
        String id = UUID.randomUUID().toString();
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO staff_schedules(id,owner_id,name,start_date,end_date,status,employee_count,assigned_days,planned_minutes,content_json,created_at,updated_at) VALUES(?,?,?,?,?,'DRAFT',?,?,?,?,?,?)",
                id, owner, name, body.startDate(), body.endDate(), checked.content().employees().size(), checked.assignedDays(), checked.plannedMinutes(), json.writeValueAsString(checked.content()), now, now);
        return get(owner, id);
    }

    /**
     * 校验并保存完整快照。已发布表仅允许用原内容撤回，最终写入仍以传入版本为条件。
     */
    @Transactional
    public Detail save(long owner, String id, Save body) {
        var previous = get(owner, id);
        version(body.version());
        if (previous.record().version() != body.version()) throw conflict();
        String name = rules.name(body.name());
        if (body.status() == null || !Set.of("DRAFT", "PUBLISHED").contains(body.status()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_STATUS", "排班状态无效");
        var checked = rules.check(previous.record().startDate(), previous.record().endDate(), body.content());
        if (previous.record().status().equals("PUBLISHED") && (!body.status().equals("DRAFT")
                || !previous.record().name().equals(name) || !previous.content().equals(checked.content())))
            throw new ApiException(HttpStatus.CONFLICT, "SCHEDULE_PUBLISHED", "排班已发布，请先撤回为草稿再修改");
        if (body.status().equals("PUBLISHED") && checked.plannedMinutes() == 0)
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_SCHEDULE", "请至少为一位员工安排班次后再发布");
        int updated = jdbc.update("UPDATE staff_schedules SET name=?,status=?,employee_count=?,assigned_days=?,planned_minutes=?,content_json=?,version=version+1,updated_at=? WHERE owner_id=? AND id=? AND version=?",
                name, body.status(), checked.content().employees().size(), checked.assignedDays(), checked.plannedMinutes(), json.writeValueAsString(checked.content()), OffsetDateTime.now(ZoneOffset.UTC), owner, id, body.version());
        if (updated == 0) conflictOrMissing(owner, id);
        return get(owner, id);
    }

    @Transactional
    public void delete(long owner, String id, long version) {
        version(version);
        if (jdbc.update("DELETE FROM staff_schedules WHERE owner_id=? AND id=? AND version=?", owner, id, version) == 0) conflictOrMissing(owner, id);
    }
    private void version(Long version) {
        if (version == null || version < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERSION", "排班版本无效");
    }
    private void conflictOrMissing(long owner, String id) {
        if (jdbc.queryForObject("SELECT count(*) FROM staff_schedules WHERE owner_id=? AND id=?", Long.class, owner, id) == 0) throw missing();
        throw conflict();
    }
    private Summary summary(ResultSet rs) throws SQLException {
        return new Summary(rs.getString("id"), rs.getString("name"), rs.getLong("version"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getString("status"), rs.getInt("employee_count"), rs.getInt("assigned_days"), rs.getInt("planned_minutes"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
    }
    private ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "SCHEDULE_NOT_FOUND", "排班表不存在或无权访问"); }
    private ApiException conflict() { return new ApiException(HttpStatus.CONFLICT, "SCHEDULE_CONFLICT", "排班表已在其他页面更新，请刷新排班后重试；当前输入已保留"); }
}
