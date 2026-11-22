package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.WorkHoursModels;
import com.wallace.whocool.vo.WorkHoursModels.*;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Service
public class WorkHoursService {
    private static final int MAX_NAME_PREFIX_LENGTH = 70;
    private static final int MAX_TRIPLE_MATRIX = 100_000;
    private static final int HISTORY_PAGE_SIZE = 10;
    private static final int MAX_HISTORY_PAGE = 1_000_000;
    private static final String COLUMNS = "id,name,version,source_filename,start_date,end_date,record_count,employee_count,total_hours,night_hours,triple_hours,subsidy_days,anomaly_count,created_at,updated_at";
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final WorkHoursWorkbook workbook;
    private final WorkHoursCalculator calculator;

    public WorkHoursService(JdbcTemplate jdbc, JsonMapper json, WorkHoursWorkbook workbook, WorkHoursCalculator calculator) {
        this.jdbc = jdbc; this.json = json; this.workbook = workbook; this.calculator = calculator;
    }

    /** 校验并计算整份考勤后，一次性保存上传原件和计算快照。 */
    @Transactional
    public Detail create(long owner, String filename, byte[] bytes, String selectedDates) {
        String source = filename == null ? "" : filename.replace('\\', '/');
        source = source.substring(source.lastIndexOf('/') + 1).strip();
        if (source.isBlank() || source.length() > 180 || source.matches("(?s).*[\\p{Cntrl}].*") || !source.toLowerCase(Locale.ROOT).endsWith(".xlsx"))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WORK_HOURS_FILE", "请上传名称不超过 180 个字符的普通 .xlsx 文件");
        var tripleDates = parseDates(selectedDates);
        var punches = workbook.read(bytes);
        if ((long) punches.stream().map(Punch::employee).distinct().count() * tripleDates.size() > MAX_TRIPLE_MATRIX)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TRIPLE_DATES", "三薪日期过多，请缩小日期范围");
        var result = calculator.calculate(punches, tripleDates);
        String id = UUID.randomUUID().toString();
        String prefix = source.substring(0, source.length() - 5);
        if (prefix.codePointCount(0, prefix.length()) > MAX_NAME_PREFIX_LENGTH) {
            // 跟数据库字符长度一致，文件名中的补充字符需要完整保存。
            prefix = prefix.substring(0, prefix.offsetByCodePoints(0, MAX_NAME_PREFIX_LENGTH));
        }
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var record = new WorkHoursModels.Record(id, prefix + " 工时 · " + id.substring(0, 8), 0, source,
                result.dates().getFirst(), result.dates().getLast(), punches.size(), result.employees().size(),
                result.employees().stream().mapToDouble(EmployeeTotal::hours).sum(),
                result.employees().stream().mapToDouble(EmployeeTotal::nightHours).sum(),
                result.employees().stream().mapToDouble(EmployeeTotal::tripleHours).sum(),
                result.employees().stream().mapToInt(EmployeeTotal::subsidyDays).sum(), result.anomalies().size(), now, now);
        jdbc.update("INSERT INTO work_hours_records(id,owner_id,name,source_filename,source_file,start_date,end_date,record_count,employee_count,total_hours,night_hours,triple_hours,subsidy_days,anomaly_count,calculation_json,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, owner, record.name(), source, bytes, record.startDate(), record.endDate(), record.recordCount(), record.employeeCount(),
                record.totalHours(), record.nightHours(), record.tripleHours(), record.subsidyDays(), record.anomalyCount(), json.writeValueAsString(result), now, now);
        return new Detail(record, result);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<WorkHoursModels.Record> list(long owner, int page) {
        if (page < 1 || page > MAX_HISTORY_PAGE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "工时记录页码无效");
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM work_hours_records WHERE owner_id=?", Long.class, owner);
        long offset = (long) (page - 1) * HISTORY_PAGE_SIZE;
        if (offset >= total) {
            return new PageView<>(List.of(), total, page, HISTORY_PAGE_SIZE);
        }
        var rows = jdbc.query("SELECT " + COLUMNS + " " + """
                FROM work_hours_records WHERE owner_id=? ORDER BY updated_at DESC, id DESC LIMIT ? OFFSET ?
                """, (rs, index) -> record(rs), owner, HISTORY_PAGE_SIZE, offset);
        return new PageView<>(rows, total, page, HISTORY_PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Detail get(long owner, String id) {
        var rows = jdbc.query("SELECT " + COLUMNS + ",calculation_json,hourly_rates,hourly_rates_version,subsidy_standard FROM work_hours_records WHERE owner_id=? AND id=?",
                (rs, n) -> new Detail(record(rs), json.readValue(rs.getString("calculation_json"), Calculation.class),
                        Arrays.asList(json.readValue(rs.getString("hourly_rates"), HourlyRate[].class)), rs.getLong("hourly_rates_version"), rs.getBigDecimal("subsidy_standard").stripTrailingZeros().toPlainString()), owner, id);
        if (rows.isEmpty()) throw missing();
        return rows.getFirst();
    }

    /** 使用独立计薪版本整批保存。旧客户端省略补贴标准时沿用已保存值。 */
    @Transactional
    public HourlyRates saveHourlyRates(long owner, String id, long version, List<HourlyRate> values, String subsidyStandard) {
        if (version < 0 || values == null || values.size() > 10000) throw invalidRates();
        var detail = get(owner, id);
        String standard = subsidyStandard == null ? detail.subsidyStandard() : subsidyStandard;
        if (!standard.matches("[0-9]{1,7}(\\.[0-9]{1,2})?") || new BigDecimal(standard).compareTo(new BigDecimal("1000000")) > 0)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SUBSIDY_STANDARD", "补贴标准必须为0至1000000之间、最多两位小数");
        var normalizedStandard = new BigDecimal(standard).stripTrailingZeros();
        var employees = new HashSet<>(detail.calculation().employees().stream().map(EmployeeTotal::employee).toList());
        var seen = new HashSet<Person>();
        var rates = new ArrayList<HourlyRate>();
        for (var value : values) {
            if (value == null || value.employee() == null || !employees.contains(value.employee()) || !seen.add(value.employee())
                    || value.rate() == null) throw invalidRates();
            if (value.manager() && value.rate().isEmpty()) { rates.add(new HourlyRate(value.employee(), "", true)); continue; }
            if (!value.rate().matches("[0-9]{1,7}(\\.[0-9]{1,2})?")) throw invalidRates();
            var rate = new BigDecimal(value.rate());
            if (rate.compareTo(new BigDecimal("1000000")) > 0) throw invalidRates();
            rates.add(new HourlyRate(value.employee(), rate.stripTrailingZeros().toPlainString(), value.manager()));
        }
        int changed = jdbc.update("UPDATE work_hours_records SET hourly_rates=?::jsonb,subsidy_standard=?,hourly_rates_version=hourly_rates_version+1,updated_at=? WHERE owner_id=? AND id=? AND hourly_rates_version=?",
                json.writeValueAsString(rates), normalizedStandard, OffsetDateTime.now(ZoneOffset.UTC), owner, id, version);
        if (changed == 0) conflictOrMissing(owner, id);
        return new HourlyRates(List.copyOf(rates), version + 1, normalizedStandard.toPlainString());
    }
    private ApiException invalidRates() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WORK_HOURS_RATES", "时薪必须为0至1000000之间、最多两位小数，且员工属于当前工时记录且不重复");
    }

    @Transactional
    public WorkHoursModels.Record rename(long owner, String id, long version, String value) {
        String name = value == null ? "" : value.strip();
        if (version < 0 || name.isBlank() || name.length() > 120 || name.matches("(?s).*[\\p{Cntrl}].*"))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WORK_HOURS_NAME", "请输入 1–120 个字符的工时名称，不能包含换行等控制字符");
        var rows = jdbc.query("UPDATE work_hours_records SET name=?,version=version+1,updated_at=? WHERE owner_id=? AND id=? AND version=? RETURNING " + COLUMNS,
                (rs, n) -> record(rs), name, OffsetDateTime.now(ZoneOffset.UTC), owner, id, version);
        if (rows.isEmpty()) conflictOrMissing(owner, id);
        return rows.getFirst();
    }

    @Transactional
    public void delete(long owner, String id, long version) {
        if (version < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERSION", "工时版本无效");
        if (jdbc.update("DELETE FROM work_hours_records WHERE owner_id=? AND id=? AND version=?", owner, id, version) == 0) conflictOrMissing(owner, id);
    }

    private void conflictOrMissing(long owner, String id) {
        if (jdbc.queryForObject("SELECT count(*) FROM work_hours_records WHERE owner_id=? AND id=?", Long.class, owner, id) == 0) throw missing();
        throw new ApiException(HttpStatus.CONFLICT, "WORK_HOURS_CONFLICT", "工时记录已在其他页面更新，请刷新后重试");
    }
    private WorkHoursModels.Record record(ResultSet rs) throws SQLException {
        return new WorkHoursModels.Record(rs.getString("id"), rs.getString("name"), rs.getLong("version"), rs.getString("source_filename"),
                rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class), rs.getInt("record_count"), rs.getInt("employee_count"),
                rs.getDouble("total_hours"), rs.getDouble("night_hours"), rs.getDouble("triple_hours"), rs.getInt("subsidy_days"), rs.getInt("anomaly_count"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
    }
    private List<LocalDate> parseDates(String value) {
        if (value == null || value.isBlank()) return List.of();
        if (value.length() > 5000) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TRIPLE_DATES", "单次最多选择 366 个三薪日期");
        var dates = new TreeSet<LocalDate>();
        try {
            for (String token : value.strip().split("[,，;；\\s]+")) {
                if (!token.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException();
                var date = LocalDate.parse(token);
                if (date.getYear() < 1) throw new IllegalArgumentException();
                dates.add(date);
            }
            if (dates.isEmpty() || dates.size() > 366) throw new IllegalArgumentException();
        } catch (IllegalArgumentException | DateTimeException error) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TRIPLE_DATES", "三薪日期格式无效，请选择最多 366 个 YYYY-MM-DD 日期");
        }
        return List.copyOf(dates);
    }
    private ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "WORK_HOURS_NOT_FOUND", "工时记录不存在或无权访问"); }
}
