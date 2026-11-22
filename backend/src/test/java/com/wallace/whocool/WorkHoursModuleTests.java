package com.wallace.whocool;

import static com.wallace.whocool.vo.WorkHoursModels.*;
import static org.assertj.core.api.Assertions.*;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.service.WorkHoursCalculator;
import com.wallace.whocool.service.WorkHoursWorkbook;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class WorkHoursModuleTests {
    private final WorkHoursWorkbook reader = new WorkHoursWorkbook();
    private final WorkHoursCalculator calculator = new WorkHoursCalculator();
    private final Person person = new Person("员工甲", "001", "门店");
    private Punch punch(String day, String time) { return new Punch(4, person, LocalDate.parse(day), LocalDateTime.parse(time)); }

    @Test void overnightNightAndTripleHoursUseTheirDifferentDateRulesAndSurviveJsonRoundTrip() throws Exception {
        var rows = reader.read(WorkHoursFixtures.simple());
        assertThat(rows.getFirst().employee().userId()).isEqualTo("001234567890123456789");
        var result = calculator.calculate(rows, List.of(LocalDate.of(2026, 8, 24), LocalDate.of(2026, 8, 25)));
        assertThat(result.daily().getFirst().rawHours()).isEqualTo(4.75);
        assertThat(result.employees().getFirst().hours()).isEqualTo(4.5);
        assertThat(result.employees().getFirst().nightHours()).isEqualTo(2.5);
        assertThat(result.employees().getFirst().tripleHours()).isEqualTo(2.5);
        assertThat(result.employees().getFirst().subsidyDays()).isEqualTo(1);
        assertThat(result.employees().getFirst().subsidyAmount()).isEqualTo(3);
        assertThat(result.night().getFirst().date()).isEqualTo(LocalDate.of(2026, 8, 23));
        assertThat(result.triple().get(1).hours()).isZero();
        var json = JsonMapper.builder().build();
        assertThat(json.readValue(json.writeValueAsString(result), Calculation.class)).isEqualTo(result);
    }

    @Test void duplicatePunchesRemainAndOnlyTheSortedLastOddPunchIsAnAnomaly() {
        var rows = List.of(punch("2026-08-01", "2026-08-01T12:00:00"), punch("2026-08-01", "2026-08-01T08:00:00"),
                punch("2026-08-01", "2026-08-01T08:00:00"), punch("2026-08-01", "2026-08-01T16:00:00"),
                punch("2026-08-01", "2026-08-01T23:00:00"));
        var result = calculator.calculate(rows, List.of());
        assertThat(result.pairs()).hasSize(2);
        assertThat(result.pairs().getFirst().hours()).isZero();
        assertThat(result.daily().getFirst().hours()).isEqualTo(4);
        assertThat(result.anomalies()).hasSize(1);
        assertThat(result.anomalies().getFirst().unmatched()).isEqualTo(LocalDateTime.parse("2026-08-01T23:00:00"));
    }

    @Test void roundingHappensPerPairBeforeDailyRoundingAndHalfHourFloor() {
        var result = calculator.calculate(List.of(punch("2026-08-01", "2026-08-01T08:00:00"), punch("2026-08-01", "2026-08-01T11:59:59")), List.of());
        assertThat(result.daily().getFirst().rawHours()).isEqualTo(4);
        assertThat(result.daily().getFirst().hours()).isEqualTo(4);
        assertThat(result.daily().getFirst().subsidyDays()).isEqualTo(1);
        var below = calculator.calculate(List.of(punch("2026-08-01", "2026-08-01T08:00:00"), punch("2026-08-01", "2026-08-01T11:59:00")), List.of());
        assertThat(below.daily().getFirst().rawHours()).isEqualTo(3.98);
        assertThat(below.daily().getFirst().hours()).isEqualTo(3.5);
        assertThat(below.daily().getFirst().subsidyDays()).isZero();
    }

    @Test void employeesWithSameNameOrUserIdButDifferentDepartmentsStaySeparateAndNightMatrixIncludesZeros() {
        var a = punch("2026-08-01", "2026-08-01T08:00:00");
        var b = new Punch(5, new Person("员工甲", "001", "其他门店"), LocalDate.of(2026, 8, 2), LocalDateTime.parse("2026-08-02T09:00:00"));
        var result = calculator.calculate(List.of(a, b), List.of(LocalDate.of(2026, 8, 1)));
        assertThat(result.employees()).hasSize(2);
        assertThat(result.night()).hasSize(4).allMatch(window -> window.hours() == 0);
        assertThat(result.triple()).hasSize(2).allMatch(window -> window.hours() == 0);
        assertThat(result.anomalies()).hasSize(2);
    }

    @Test void numericDatesUseBothExcelEpochsAndSecondPrecision() throws Exception {
        for (boolean epoch1904 : List.of(false, true)) {
            var epoch = (epoch1904 ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 30)).atStartOfDay();
            String row = "<row r='4'>" + WorkHoursFixtures.inline("A4", "甲") + WorkHoursFixtures.inline("B4", "00001")
                    + "<c r='D4'><v>45000</v></c><c r='E4'><v>45000.5</v></c></row>";
            var result = reader.read(WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER + row, epoch1904, "原始记录", null));
            assertThat(result.getFirst().attendanceDate()).isEqualTo(epoch.plusDays(45000).toLocalDate());
            assertThat(result.getFirst().punchTime()).isEqualTo(epoch.plusDays(45000).plusHours(12));
        }
    }

    @Test void sharedStringsReorderedColumnsAndAnOptionalDepartmentAreSupported() throws Exception {
        String header = "<row r='6'>" + WorkHoursFixtures.inline("A6", "考勤时间") + WorkHoursFixtures.inline("B6", "UserId")
                + WorkHoursFixtures.inline("C6", "考勤日期") + WorkHoursFixtures.inline("D6", "姓名") + "</row>";
        String row = "<row r='9'>" + WorkHoursFixtures.inline("A9", "2026/8/2 7:57:01") + "<c r='B9' t='s'><v>0</v></c>"
                + WorkHoursFixtures.inline("C9", "26-08-02 星期日") + "<c r='D9' t='s'><v>1</v></c></row>";
        var result = reader.read(WorkHoursFixtures.workbook(header + row, false, "原始记录", "<si><t>0001234567890123456789</t></si><si><r><t>员</t></r><r><t>工</t></r></si>"));
        assertThat(result.getFirst().employee()).isEqualTo(new Person("员工", "0001234567890123456789", ""));
        assertThat(result.getFirst().sourceRow()).isEqualTo(9);
        assertThat(result.getFirst().punchTime()).isEqualTo(LocalDateTime.parse("2026-08-02T07:57:01"));
    }

    @Test
    void phoneticAnnotationsDoNotChangeHeadersOrEmployeeIdentity() throws Exception {
        String header = WorkHoursFixtures.HEADER.replace("<t>姓名</t>",
                "<t>姓名</t><rPh sb='0' eb='2'><t>せいめい</t></rPh>");
        String row = "<row r='4'><c r='A4' t='s'><v>0</v></c>"
                + WorkHoursFixtures.inline("B4", "001")
                + WorkHoursFixtures.inline("D4", "2026-08-01")
                + WorkHoursFixtures.inline("E4", "2026-08-01T08:00:01") + "</row>";
        String strings = "<si><r><t>员工</t></r><r><t>甲</t></r>"
                + "<rPh sb='2' eb='3'><t>こう</t></rPh></si>";

        var punches = reader.read(WorkHoursFixtures.workbook(header + row, false, "原始记录", strings));

        assertThat(punches).hasSize(1);
        assertThat(punches.getFirst().employee()).isEqualTo(new Person("员工甲", "001", ""));
        assertThat(punches.getFirst().punchTime()).isEqualTo(LocalDateTime.parse("2026-08-01T08:00:01"));
    }

    @Test
    void missingSharedStringReportsTheOriginalRow() throws Exception {
        String row = "<row r='8'><c r='A8' t='s'><v>1</v></c></row>";
        String strings = "<si><t>甲</t></si>";
        byte[] workbook = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER + row, false, "原始记录", strings);

        assertThatThrownBy(() -> reader.read(workbook))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("第 8 行：单元格文本引用无效");
    }

    @Test
    void invalidDateUsesSourceRowWithoutEchoingTheCellContents() throws Exception {
        String invalidDate = "invalid-date-".repeat(10);
        String row = WorkHoursFixtures.row(8, "甲", "001", invalidDate, "2026-08-01 08:00");
        byte[] workbook = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER + row, false, "原始记录", null);

        assertThatThrownBy(() -> reader.read(workbook))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("第 8 行：日期格式无效")
                .hasMessageNotContaining("invalid-date");
    }

    @Test void formulasBadDatesAndMissingFieldsStopTheWholeCalculationWithOriginalRowNumbers() throws Exception {
        String row = WorkHoursFixtures.row(8, "甲", "01", "2026-02-30", "2026-08-01 08:00");
        byte[] badDate = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER + row, false, "原始记录", null);
        assertThatThrownBy(() -> reader.read(badDate)).isInstanceOf(ApiException.class).hasMessageContaining("第 8 行").hasMessageContaining("日期格式无效");
        row = WorkHoursFixtures.row(9, "甲", "01", "2026-08-01", "2026-08-01 08:00").replace("<c r='B9' t='inlineStr'><is><t>01</t></is></c>", "<c r='B9'><f>1</f><v>1</v></c>");
        byte[] formula = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER + row, false, "原始记录", null);
        assertThatThrownBy(() -> reader.read(formula)).isInstanceOf(ApiException.class).hasMessageContaining("第 9 行").hasMessageContaining("不能使用公式");
        byte[] missing = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER + WorkHoursFixtures.row(10, "", "01", "2026-08-01", "2026-08-01 08:00"), false, "原始记录", null);
        assertThatThrownBy(() -> reader.read(missing)).isInstanceOf(ApiException.class).hasMessageContaining("第 10 行").hasMessageContaining("缺少内容：姓名");
    }

    @Test void wrongSheetDuplicateHeadersCorruptArchivesAndOversizedExpandedFilesAreRejected() throws Exception {
        byte[] wrongSheet = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER, false, "打卡记录", null);
        assertThatThrownBy(() -> reader.read(wrongSheet)).isInstanceOf(ApiException.class).hasMessageContaining("原始记录");
        byte[] duplicate = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER.replace("</row>", WorkHoursFixtures.inline("F3", "UserId") + "</row>"), false, "原始记录", null);
        assertThatThrownBy(() -> reader.read(duplicate)).isInstanceOf(ApiException.class).hasMessageContaining("必填列名称重复");
        assertThatThrownBy(() -> reader.read(new byte[] {1, 2, 3})).isInstanceOf(ApiException.class);
        byte[] bomb = WorkHoursFixtures.zip(Map.of("large.xml", "x".repeat(33 * 1024 * 1024)));
        assertThatThrownBy(() -> reader.read(bomb)).isInstanceOf(ApiException.class).hasMessageContaining("解压后过大");
        byte[] entity = WorkHoursFixtures.zip(Map.of("xl/workbook.xml", "<!DOCTYPE x [<!ENTITY secret SYSTEM 'file:///etc/passwd'>]><x>&secret;</x>"));
        assertThatThrownBy(() -> reader.read(entity)).isInstanceOf(ApiException.class).hasMessageNotContaining("root:");
    }

    @Test void matchesTheExistingPythonAlgorithmAcrossAnonymizedSecondsDuplicatesDepartmentsAndSelectedDates() throws Exception {
        var json = JsonMapper.builder().build();
        try (var resource = getClass().getResourceAsStream("/work-hours/reference.json")) {
            assertThat(resource).isNotNull();
            var fixture = json.readTree(resource);
            var expected = json.readValue(fixture.path("expected").toString(), Calculation.class);
            var actual = calculator.calculate(expected.punches(), expected.tripleDates());
            assertThat(actual.employees()).containsExactlyElementsOf(expected.employees());
            assertThat(actual.daily()).containsExactlyInAnyOrderElementsOf(expected.daily());
            assertThat(actual.pairs()).containsExactlyInAnyOrderElementsOf(expected.pairs());
            assertThat(actual.anomalies()).containsExactlyInAnyOrderElementsOf(expected.anomalies());
            assertThat(actual.night()).containsExactlyElementsOf(expected.night());
            assertThat(actual.triple()).containsExactlyElementsOf(expected.triple());
        }
    }
}
