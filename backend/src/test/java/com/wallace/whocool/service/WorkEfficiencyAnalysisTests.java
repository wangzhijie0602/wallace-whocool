package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.ScheduleModels;
import com.wallace.whocool.vo.WorkHoursModels.Person;
import com.wallace.whocool.vo.WorkHoursModels.Punch;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkEfficiencyAnalysisTests {
    private final LocalDate day = LocalDate.of(2026, 10, 1);
    private final Person employee = new Person("甲", "01", "一店");
    private final WorkHoursCalculator calculator = new WorkHoursCalculator();

    private Punch punch(int offset, int hour) {
        var date = day.plusDays(offset);
        return new Punch(1, employee, date, date.atTime(hour, 0));
    }

    @Test
    void doesNotConflateMissingDatesUnmatchedIdsAndIncompletePunches() {
        var data = calculator.calculate(List.of(punch(0, 8), punch(0, 12), punch(2, 8)), List.of());
        var shift = new ScheduleModels.Shift("n", "晚", "22:00", "03:00", 30, "green");
        var schedule = new ScheduleModels.Content(List.of(new ScheduleModels.Employee("a", "甲", "", "01"),
                new ScheduleModels.Employee("b", "乙", "", "1")), List.of(shift), List.of(
                new ScheduleModels.Cell("a", day.plusDays(1), List.of("n"), false, ""),
                new ScheduleModels.Cell("b", day, List.of("n"), false, ""),
                new ScheduleModels.Cell("a", day.plusDays(2), List.of("n"), false, "")), "");
        var facts = WorkEfficiencyAnalysis.summarize(data, schedule, true, BigDecimal.TEN, day.plusDays(4));
        assertThat(facts.metrics()).contains(new Metric("排班无打卡人日", 1), new Metric("工号未匹配人日", 1),
                new Metric("缺记录天数", 1), new Metric("打卡待核对人日", 1));
        assertThat(facts.toString()).contains("同期计划 13.5", "不计算人效").doesNotContain("件/工时");
    }

    @Test
    void invalidDatesMixedDepartmentsAndOpenPeriodsNeverProduceProductivity() {
        var other = new Person("乙", "02", "二店");
        var mixed = calculator.calculate(List.of(punch(0, 8), punch(0, 12),
                new Punch(3, other, day, day.atTime(8, 0)), new Punch(4, other, day, day.atTime(12, 0))), List.of());
        var wrong = calculator.calculate(List.of(new Punch(1, employee, day, day.plusDays(1).atTime(8, 0)),
                new Punch(2, employee, day, day.plusDays(1).atTime(12, 0))), List.of());
        for (var data : List.of(mixed, wrong)) {
            assertThat(WorkEfficiencyAnalysis.summarize(data, null, true, BigDecimal.TEN, day.plusDays(3)).toString())
                    .contains("不计算人效").doesNotContain("件/工时");
        }
        var valid = calculator.calculate(List.of(punch(0, 8), punch(0, 12)), List.of());
        assertThat(WorkEfficiencyAnalysis.summarize(valid, null, true, BigDecimal.ZERO, day).toString())
                .contains("尚未结束");
        assertThat(WorkEfficiencyAnalysis.summarize(valid, null, true, BigDecimal.ZERO, day.plusDays(1)).toString())
                .contains("人效 0 件/工时");
    }

    @Test
    void zeroHoursAndIncompleteAttendanceAreNotValidDenominators() {
        var zero = calculator.calculate(List.of(punch(0, 8), punch(0, 8)), List.of());
        var incomplete = calculator.calculate(List.of(punch(0, 8), punch(0, 12), punch(0, 14)), List.of());
        for (var data : List.of(zero, incomplete)) {
            assertThat(WorkEfficiencyAnalysis.summarize(data, null, true, BigDecimal.TEN, day.plusDays(1)).toString())
                    .contains("不计算人效").doesNotContain("件/工时");
        }
    }
}
