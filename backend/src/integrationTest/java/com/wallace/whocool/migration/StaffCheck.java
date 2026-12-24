package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.expectConstraint;
import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.WorkHoursFixtures;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.ScheduleMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.mapper.WorkHoursMapper;
import com.wallace.whocool.service.SchedulePlanner;
import com.wallace.whocool.service.ScheduleRules;
import com.wallace.whocool.service.ScheduleService;
import com.wallace.whocool.service.WorkHoursCalculator;
import com.wallace.whocool.service.WorkHoursService;
import com.wallace.whocool.service.WorkHoursWorkbook;
import com.wallace.whocool.vo.ScheduleModels.Cell;
import com.wallace.whocool.vo.ScheduleModels.Content;
import com.wallace.whocool.vo.ScheduleModels.Create;
import com.wallace.whocool.vo.ScheduleModels.Employee;
import com.wallace.whocool.vo.ScheduleModels.Save;
import com.wallace.whocool.vo.ScheduleModels.Segment;
import com.wallace.whocool.vo.ScheduleModels.Shift;
import com.wallace.whocool.vo.WorkHoursModels.HourlyRate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 两个模块均按网站用户隔离。仅在开发库回滚事务内使用无门店绑定的临时用户。 */
final class StaffCheck {
    private static final LocalDate START = LocalDate.of(2026, 1, 31);
    private static final LocalDate END = START.plusDays(1);

    private StaffCheck() {
    }

    static void verify(SqlSession session, String key) throws Exception {
        var users = session.getMapper(UserMapper.class);
        long owner = users.create("hr-" + key, "disabled-test-hash", null).id();
        long other = users.findByUsername(key).id();
        var json = JsonMapper.builder().build();
        verifyHours(session, owner, other, json);
        verifySchedule(session.getMapper(ScheduleMapper.class), owner, other, json);
    }

    private static void verifyHours(SqlSession session, long owner, long other, JsonMapper json) throws Exception {
        var data = session.getMapper(WorkHoursMapper.class);
        var service = new WorkHoursService(data, json, new WorkHoursWorkbook(), new WorkHoursCalculator());
        byte[] bytes = WorkHoursFixtures.monthEnd();
        var created = service.create(owner, "考勤/月末.xlsx", bytes, END.toString());
        String id = created.record().id();
        var stored = service.get(owner, id);
        var record = stored.record();
        require(session.getMapper(BusinessChecks.Samples.class).matchesWorkbook(owner, id, bytes)
                && stored.calculation().equals(created.calculation()) && "月末.xlsx".equals(record.sourceFilename()),
                "考勤工作簿与计算快照完整回查");
        require(record.startDate().equals(START) && record.endDate().equals(END) && record.employeeCount() == 2
                && record.recordCount() == 3 && record.anomalyCount() == 1 && record.subsidyDays() == 1
                && record.totalHours() == 4.5 && record.nightHours() == 2.5 && record.tripleHours() == 2.5,
                "跨月打卡、夜班、自然日三薪与异常");
        require(service.list(owner, 1).items().getFirst().equals(record) && service.list(owner, 2).items().isEmpty(),
                "工时分页");
        var employees = stored.calculation().employees();
        var worker = employees.stream().filter(row -> "001234567890123456789".equals(row.employee().userId()))
                .findFirst().orElseThrow().employee();
        var manager = employees.stream().filter(row -> "002".equals(row.employee().userId())).findFirst()
                .orElseThrow().employee();
        var rates = List.of(new HourlyRate(worker, "22.30"), new HourlyRate(manager, "", true));
        expectConstraint(() -> data.saveRates("[{},{},{}]", BigDecimal.ONE, OffsetDateTime.now(), owner, id, 0),
                "ck_work_hours_rate_count");
        expect(400, "INVALID_WORK_HOURS_RATES", () -> service.saveHourlyRates(owner, id, 0,
                List.of(rates.getFirst(), rates.getFirst()), "4"));
        service.saveHourlyRates(owner, id, 0, rates, "4.50");
        var renamed = service.rename(owner, id, 0, "  一月工时  ");
        require(renamed.version() == 1 && "一月工时".equals(renamed.name()), "计薪不递增名称版本");
        expect(409, "WORK_HOURS_CONFLICT", () -> service.saveHourlyRates(owner, id, 0, rates, "8"));
        expect(409, "WORK_HOURS_CONFLICT", () -> service.rename(owner, id, 0, "旧名称"));
        service.saveHourlyRates(owner, id, 1, rates, null);
        var updated = service.get(owner, id);
        require(updated.hourlyRatesVersion() == 2 && updated.record().version() == 1
                && updated.hourlyRates().equals(List.of(new HourlyRate(worker, "22.3"), rates.getLast()))
                && "4.5".equals(updated.subsidyStandard()), "时薪、管理人员与省略补贴标准");
        expect(404, "WORK_HOURS_NOT_FOUND", () -> service.get(other, id));
        expect(404, "WORK_HOURS_NOT_FOUND", () -> service.rename(other, id, 1, "越权"));
        require(data.delete(other, id, 1) == 0 && data.saveRates("[]", BigDecimal.ZERO, OffsetDateTime.now(),
                other, id, 2) == 0, "计薪与删除归属隔离");
        expect(409, "WORK_HOURS_CONFLICT", () -> service.delete(owner, id, 0));
        service.delete(owner, id, 1);
        expect(404, "WORK_HOURS_NOT_FOUND", () -> service.get(owner, id));
    }

    private static void verifySchedule(ScheduleMapper data, long owner, long other, JsonMapper json) {
        var rules = new ScheduleRules();
        var service = new ScheduleService(data, json, rules);
        var employee = new Employee(UUID.randomUUID().toString(), "员工甲", "前台", "001");
        var night = new Shift(UUID.randomUUID().toString(), "夜班", "22:00", "06:00", 30, "purple");
        var day = new Shift(UUID.randomUUID().toString(), "早班", "08:00", "16:00", 60, "green");
        var shifts = List.of(night, day);
        var empty = new Content(List.of(employee), shifts, List.of(), "");
        String name = "月末排班";
        String id = service.create(owner, new Create(name, START, END, empty)).record().id();
        expect(400, "EMPTY_SCHEDULE", () -> service.save(owner, id, new Save(name, 0L, "PUBLISHED", empty)));
        expectConstraint(() -> data.save(name, "PUBLISHED", 1, 0, 0, json.writeValueAsString(empty),
                OffsetDateTime.now(), owner, id, 0), "ck_schedule_publish_minutes");
        var first = new Cell(employee.id(), START, List.of(night.id()), false, "");
        var content = new Content(empty.employees(), shifts, List.of(first), "跨月");
        var draft = service.save(owner, id, new Save(name, 0L, "DRAFT", content));
        require(draft.record().plannedMinutes() == 450 && draft.content().equals(content), "跨月夜班扣除休息");
        var needs = List.of(new SchedulePlanner.Need("前台", day.id(), 1, List.of(employee.id())));
        var planner = new SchedulePlanner(rules);
        var request = new SchedulePlanner.Request(1L, END, 180, needs, false);
        require(planner.plan(draft, request).coverage().getFirst().blocked() == 1, "排班建议遵守跨月休息间隔");
        var overlap = new Cell(employee.id(), END, List.of(), false, "", List.of(
                new Segment(UUID.randomUUID().toString(), 300, 420, 0, "早段", "blue", "")));
        var invalid = new Content(empty.employees(), shifts, List.of(first, overlap), "");
        expect(400, "INVALID_SCHEDULE", () -> service.save(owner, id, new Save(name, 1L, "DRAFT", invalid)));
        var published = service.save(owner, id, new Save(name, 1L, "PUBLISHED", content));
        require(published.record().version() == 2 && service.list(owner, 1).items().getFirst().equals(published.record()),
                "发布及排班列表");
        expect(409, "SCHEDULE_CHANGED", () -> planner.plan(published, request));
        expect(409, "SCHEDULE_CONFLICT", () -> service.save(owner, id, new Save(name, 1L, "DRAFT", content)));
        expect(409, "SCHEDULE_PUBLISHED", () -> service.save(owner, id, new Save("变更", 2L, "DRAFT", content)));
        expect(404, "SCHEDULE_NOT_FOUND", () -> service.get(other, id));
        require(data.delete(other, id, 2) == 0 && data.save(name, "DRAFT", 1, 0, 0, json.writeValueAsString(empty),
                OffsetDateTime.now(), other, id, 2) == 0, "排班写入归属隔离");
        var withdrawn = service.save(owner, id, new Save(name, 2L, "DRAFT", content));
        require(withdrawn.record().version() == 3 && withdrawn.content().equals(content), "原样撤回");
        expect(409, "SCHEDULE_CONFLICT", () -> service.delete(owner, id, 2));
        service.delete(owner, id, 3);
        expect(404, "SCHEDULE_NOT_FOUND", () -> service.get(owner, id));
    }

    private static void expect(int status, String code, Runnable action) {
        try {
            action.run();
        } catch (ApiException error) {
            require(error.status().value() == status && code.equals(error.code()), code);
            return;
        }
        throw new IllegalStateException("预期工时或排班业务异常 " + code);
    }
}
