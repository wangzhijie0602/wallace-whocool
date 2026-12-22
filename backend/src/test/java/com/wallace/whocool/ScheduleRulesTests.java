package com.wallace.whocool;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.service.ScheduleRules;
import com.wallace.whocool.service.SchedulePlanner;
import com.wallace.whocool.service.SchedulePlanner.Need;
import com.wallace.whocool.service.SchedulePlanner.Request;
import com.wallace.whocool.vo.ScheduleModels.*;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ScheduleRulesTests {
    private final ScheduleRules rules = new ScheduleRules();
    private final LocalDate monday = LocalDate.of(2026, 11, 2);
    private final Employee employee = new Employee("11111111-1111-4111-8111-111111111111", "员工甲", "前台", "01");
    private final Shift day = new Shift("22222222-2222-4222-8222-222222222222", "早班", "08:00", "16:00", 60, "green");
    private final Shift night = new Shift("33333333-3333-4333-8333-333333333333", "夜班", "22:00", "09:00", 60, "purple");
    private Content content(List<Cell> cells) { return new Content(List.of(employee), List.of(day, night), cells, ""); }
    private Cell cell(LocalDate date, Shift shift) { return new Cell(employee.id(), date, List.of(shift.id()), false, ""); }

    private final SchedulePlanner planner = new SchedulePlanner(rules);

    private Detail draft(Content content) {
        return new Detail(new Summary("id", "草稿", 0, monday, monday.plusDays(6), "DRAFT",
                content.employees().size(), 0, 0, null, null), content);
    }

    @Test void reassignsFlexibleStaffWithoutDoubleBookingOrDisclosingNames() {
        var other = new Employee("44444444-4444-4444-8444-444444444444", "员工乙", "前台", "02");
        var detail = draft(new Content(List.of(employee, other), List.of(day, night), List.of(), "隐私"));
        var needs = List.of(new Need("前台", day.id(), 1, List.of(employee.id(), other.id())),
                new Need("前台", night.id(), 2, List.of(employee.id())));
        var request = new Request(0L, monday, 600, needs, false);
        var result = planner.plan(detail, request);
        assertThat(result.additions()).hasSize(2).contains(cell(monday, night));
        assertThat(result.coverage().getLast().missing()).isOne();
        assertThat(planner.facts(request, result).toString()).doesNotContain("员工甲", "员工乙", "前台", "隐私", employee.id());
        assertThatThrownBy(() -> planner.plan(detail, new Request(0L, monday, 600,
                List.of(new Need("后厨", day.id(), 1, List.of(employee.id()))), false))).isInstanceOf(ApiException.class);
    }

    @Test void checksPreviousNightCustomSegmentsRestAndExistingCoverage() {
        var date = monday.plusDays(1);
        var need = List.of(new Need("前台", day.id(), 1, List.of(employee.id())));
        var request = new Request(0L, date, 600, need, false);
        var prior = new Segment("55555555-5555-4555-8555-555555555555", 1080, 1320, 0, "晚班", "green", "");
        var detail = draft(content(List.of(new Cell(employee.id(), monday, List.of(), false, "", List.of(prior)))));
        assertThat(planner.plan(detail, request).additions()).hasSize(1);
        assertThat(planner.plan(detail, new Request(0L, date, 601, need, false)).additions()).isEmpty();
        assertThat(planner.plan(draft(content(List.of(cell(monday, night)))), request).coverage().getFirst().blocked()).isOne();
        assertThat(planner.plan(draft(content(List.of(cell(date, day)))), request).coverage().getFirst().existing()).isOne();
        var rest = new Cell(employee.id(), date.plusDays(1), List.of(), true, "");
        var overnight = new Request(0L, date, 0, List.of(new Need("前台", night.id(), 1, List.of(employee.id()))), false);
        assertThat(planner.plan(draft(content(List.of(rest))), overnight).coverage().getFirst().blocked()).isOne();
    }

    @Test void deductsBreaksAndDistinguishesRestFromUnassigned() {
        var checked = rules.check(monday, monday.plusDays(6), content(List.of(cell(monday, day), new Cell(employee.id(), monday.plusDays(1), List.of(), true, "调休"))));
        assertThat(checked.assignedDays()).isEqualTo(2);
        assertThat(checked.plannedMinutes()).isEqualTo(420);
        assertThat(checked.content().cells().get(1).rest()).isTrue();
    }
    @Test void rejectsOverlapsAcrossMidnightAndAcrossConsecutiveDays() {
        assertThatThrownBy(() -> rules.check(monday, monday.plusDays(6), content(List.of(cell(monday, night), cell(monday.plusDays(1), day)))))
                .isInstanceOf(ApiException.class).hasMessageContaining("员工甲").hasMessageContaining("时间重叠");
        var duplicate = new Cell(employee.id(), monday, List.of(day.id(), night.id(), day.id()), false, "");
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(duplicate)))).hasMessageContaining("不能重复");
    }
    @Test void allowsTouchingShiftsAndCountsTheirNetMinutes() {
        var late = new Shift(night.id(), "晚班", "16:00", "00:00", 30, "blue");
        var value = new Content(List.of(employee), List.of(day, late), List.of(new Cell(employee.id(), monday, List.of(day.id(), late.id()), false, "分段班")), "");
        assertThat(rules.check(monday, monday, value).plannedMinutes()).isEqualTo(870);
    }
    @Test void breaksDoNotMakeOverlappingAttendanceIntervalsValid() {
        var later = new Shift(night.id(), "中班", "15:00", "20:00", 60, "blue");
        var value = new Content(List.of(employee), List.of(day, later), List.of(new Cell(employee.id(), monday, List.of(day.id(), later.id()), false, "")), "");
        assertThatThrownBy(() -> rules.check(monday, monday, value)).hasMessageContaining("时间重叠");
    }
    @Test void validatesPeriodAndEveryCellReference() {
        assertThatCode(() -> rules.check(monday, monday.plusDays(92), rules.defaults())).doesNotThrowAnyException();
        assertThatThrownBy(() -> rules.check(monday, monday.plusDays(93), rules.defaults())).hasMessageContaining("93");
        assertThatThrownBy(() -> rules.check(monday, monday.minusDays(1), rules.defaults())).hasMessageContaining("起止日期");
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(cell(monday.plusDays(1), day))))).hasMessageContaining("日期无效");
        var missingShift = new Content(List.of(employee), List.of(), List.of(cell(monday, day)), "");
        assertThatThrownBy(() -> rules.check(monday, monday, missingShift)).hasMessageContaining("班次不存在");
        var missingEmployee = new Content(List.of(), List.of(day), List.of(cell(monday, day)), "");
        assertThatThrownBy(() -> rules.check(monday, monday, missingEmployee)).hasMessageContaining("员工或日期无效");
    }
    @Test void rejectsDuplicateEmployeeNumbersAndDuplicateCells() {
        var other = new Employee(night.id(), "员工乙", "", " 01 ");
        assertThatThrownBy(() -> rules.check(monday, monday, new Content(List.of(employee, other), List.of(day), List.of(), ""))).hasMessageContaining("工号不能重复");
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(cell(monday, day), cell(monday, night))))).hasMessageContaining("同一天不能重复");
    }
    @Test void validatesShiftTimesBreaksAndPalette() {
        for (var shift : List.of(
                new Shift(day.id(), "无效", "08:00", "08:00", 0, "green"),
                new Shift(day.id(), "无效", "08:00", "16:00", 480, "green"),
                new Shift(day.id(), "无效", "24:00", "16:00", 0, "green"),
                new Shift(day.id(), "无效", "08:00", "16:00", 0, "<script>"))) {
            assertThatThrownBy(() -> rules.check(monday, monday, new Content(List.of(employee), List.of(shift), List.of(), ""))).isInstanceOf(ApiException.class);
        }
    }
    @Test void validatesRestAndTrimsHumanInput() {
        var invalidRest = new Cell(employee.id(), monday, List.of(day.id()), true, "");
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(invalidRest)))).hasMessageContaining("请选择班次或设为休息");
        var emptyWork = new Cell(employee.id(), monday, List.of(), false, "");
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(emptyWork)))).hasMessageContaining("请选择班次或设为休息");
        assertThat(rules.name("  11 月排班  ")).isEqualTo("11 月排班");
        assertThatThrownBy(() -> rules.name("名称\n换行")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> rules.check(monday, monday, null)).isInstanceOf(ApiException.class);
    }
    @Test void supportsIndependentSplitPeriodsWithoutCreatingShiftTemplates() {
        var morning = new Segment(day.id(), 480, 720, 15, "开店", "green", "负责前台");
        var evening = new Segment(night.id(), 840, 1080, 30, "晚高峰", "blue", "");
        var value = new Content(List.of(employee), List.of(), List.of(new Cell(employee.id(), monday, List.of(), false, "", List.of(morning, evening))), "");
        var checked = rules.check(monday, monday, value);
        assertThat(checked.plannedMinutes()).isEqualTo(435);
        assertThat(checked.assignedDays()).isEqualTo(1);
        assertThat(checked.content().cells().getFirst().segments()).containsExactly(morning, evening);
    }
    @Test void independentPeriodsConflictWithTemplatesAndFollowingDays() {
        var overlap = new Segment(night.id(), 900, 1080, 0, "午高峰", "blue", "");
        var mixed = new Cell(employee.id(), monday, List.of(day.id()), false, "", List.of(overlap));
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(mixed)))).hasMessageContaining("时间重叠");
        var overnight = new Segment(night.id(), 1320, 1980, 30, "跨夜工作", "purple", "");
        var first = new Cell(employee.id(), monday, List.of(), false, "", List.of(overnight));
        assertThatThrownBy(() -> rules.check(monday, monday.plusDays(1), content(List.of(first, cell(monday.plusDays(1), day)))))
                .hasMessageContaining("时间重叠");
    }
    @Test void independentPeriodsValidateBoundsBreaksRestAndUniqueIdentity() {
        for (var segment : List.of(
                new Segment(day.id(), -15, 60, 0, "无效", "green", ""),
                new Segment(day.id(), 1440, 1500, 0, "无效", "green", ""),
                new Segment(day.id(), 60, 60, 0, "无效", "green", ""),
                new Segment(day.id(), 0, 1440, 0, "无效", "green", ""),
                new Segment(day.id(), 60, 120, 60, "无效", "green", ""))) {
            var value = content(List.of(new Cell(employee.id(), monday, List.of(), false, "", List.of(segment))));
            assertThatThrownBy(() -> rules.check(monday, monday, value)).isInstanceOf(ApiException.class).hasMessageContaining("时段");
        }
        var valid = new Segment(day.id(), 480, 600, 0, "工作", "green", "");
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(new Cell(employee.id(), monday, List.of(), true, "", List.of(valid))))))
                .hasMessageContaining("请选择班次或设为休息");
        var duplicate = new Cell(employee.id(), monday, List.of(), false, "", List.of(valid, valid));
        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(duplicate)))).hasMessageContaining("标识不能重复");
    }
    @Test
    void explicitNullSegmentGetsAValidationError() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var value = json.readValue("""
                {"employeeId":"11111111-1111-4111-8111-111111111111","date":"2026-11-02",
                 "shiftIds":[],"rest":false,"note":"","segments":[null]}
                """, Cell.class);

        assertThatThrownBy(() -> rules.check(monday, monday, content(List.of(value))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("工作时段无效");
    }

    @Test void oldSavedCellsWithoutSegmentsStillDeserializeAndValidate() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var value = json.readValue("""
            {"employeeId":"11111111-1111-4111-8111-111111111111","date":"2026-11-02",
             "shiftIds":["22222222-2222-4222-8222-222222222222"],"rest":false,"note":"旧排班"}
            """, Cell.class);
        assertThat(value.segments()).isEmpty();
        assertThat(rules.check(monday, monday, content(List.of(value))).plannedMinutes()).isEqualTo(420);
    }
}
