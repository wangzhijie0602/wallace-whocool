package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.ScheduleModels.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 同时校验完整快照，任何错误均不保存部分排班。 */
@Component
public class ScheduleRules {
    public record Checked(Content content, int assignedDays, int plannedMinutes) { }
    private record Interval(long start, long end, String label) { }
    private static final int MAX_SCHEDULE_DAYS = 93;
    private static final int MAX_EMPLOYEES = 200;
    private static final int MAX_SHIFT_TEMPLATES = 24;
    private static final int MAX_CELL_COUNT = MAX_EMPLOYEES * MAX_SCHEDULE_DAYS;
    private static final int MAX_PERIODS_PER_DAY = 48;
    private static final int MINUTES_PER_DAY = 1_440;
    private static final int MAX_END_MINUTE = 2 * (MINUTES_PER_DAY - 1);
    private static final Set<String> COLORS = Set.of("green", "blue", "amber", "purple", "rose", "slate");

    public String name(String value) { return text(value, 120, true, "排班名称"); }

    /** 周期包含开始与结束日期，限制为 0001 至 9998 年内最多 93 个自然日。 */
    public void dates(LocalDate start, LocalDate end) {
        if (start == null || end == null || start.getYear() < 1 || end.getYear() > 9998
                || end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= MAX_SCHEDULE_DAYS)
            throw invalid("请选择起止日期，每张排班表最多包含 93 天");
    }

    /** 校验整个排班并计算摘要。时间重叠按跨日的完整工作区间检查。 */
    public Checked check(LocalDate start, LocalDate end, Content value) {
        dates(start, end);
        if (value == null || value.employees() == null || value.shifts() == null || value.cells() == null)
            throw invalid("员工、班次和排班内容不能为空");
        if (value.employees().size() > MAX_EMPLOYEES || value.shifts().size() > MAX_SHIFT_TEMPLATES
                || value.cells().size() > MAX_CELL_COUNT)
            throw invalid("每张排班表最多包含 200 位员工、24 种班次和 18600 个排班日期");
        var employees = new LinkedHashMap<String, Employee>();
        var numbers = new HashSet<String>();
        for (var employee : value.employees()) {
            if (employee == null) throw invalid("员工信息无效");
            id(employee.id());
            var normalized = new Employee(employee.id(), text(employee.name(), 60, true, "员工姓名"),
                    text(employee.position(), 60, false, "岗位"), text(employee.number(), 40, false, "工号"));
            if (employees.putIfAbsent(employee.id(), normalized) != null) throw invalid("员工不能重复");
            if (!normalized.number().isEmpty() && !numbers.add(normalized.number().toLowerCase(Locale.ROOT)))
                throw invalid("员工工号不能重复：" + normalized.number());
        }
        var shifts = new LinkedHashMap<String, Shift>();
        var shiftNames = new HashSet<String>();
        for (var shift : value.shifts()) {
            if (shift == null) throw invalid("班次信息无效");
            id(shift.id());
            String label = text(shift.name(), 24, true, "班次名称");
            if (!COLORS.contains(Objects.toString(shift.color(), ""))) throw invalid("请选择有效的班次颜色");
            int duration = duration(shift);
            if (shift.breakMinutes() < 0 || shift.breakMinutes() >= duration) throw invalid(label + "的休息时长必须小于班次时长");
            var normalized = new Shift(shift.id(), label, shift.startTime(), shift.endTime(), shift.breakMinutes(), shift.color());
            if (shifts.putIfAbsent(shift.id(), normalized) != null || !shiftNames.add(label)) throw invalid("班次不能重复");
        }
        var cells = new ArrayList<Cell>();
        var cellKeys = new HashSet<String>();
        var segmentIds = new HashSet<String>();
        var intervals = new HashMap<String, List<Interval>>();
        int planned = 0;
        for (var cell : value.cells()) {
            if (cell == null || !employees.containsKey(cell.employeeId()) || cell.date() == null
                    || cell.date().isBefore(start) || cell.date().isAfter(end) || cell.shiftIds() == null)
                throw invalid("排班员工或日期无效，请重新选择");
            if (!cellKeys.add(cell.employeeId() + "/" + cell.date())) throw invalid("同一员工在同一天不能重复安排");
            if ((cell.rest() && (!cell.shiftIds().isEmpty() || !cell.segments().isEmpty()))
                    || (!cell.rest() && cell.shiftIds().isEmpty() && cell.segments().isEmpty()))
                throw invalid("请选择班次或设为休息");
            if (cell.shiftIds().size() > MAX_SHIFT_TEMPLATES
                    || new HashSet<>(cell.shiftIds()).size() != cell.shiftIds().size())
                throw invalid("同一天的班次不能重复");
            if (cell.shiftIds().size() + cell.segments().size() > MAX_PERIODS_PER_DAY) {
                throw invalid("每位员工每天最多安排 48 个时段");
            }
            for (String shiftId : cell.shiftIds()) {
                var shift = shifts.get(shiftId);
                if (shift == null) throw invalid("排班使用的班次不存在，请先移除该班次的安排");
                long from = cell.date().toEpochDay() * MINUTES_PER_DAY + minutes(shift.startTime());
                int duration = duration(shift);
                intervals.computeIfAbsent(cell.employeeId(), ignored -> new ArrayList<>())
                        .add(new Interval(from, from + duration, cell.date() + " " + shift.name()));
                planned += duration - shift.breakMinutes();
            }
            var segments = new ArrayList<Segment>();
            for (var segment : cell.segments()) {
                if (segment == null) throw invalid("工作时段无效");
                id(segment.id());
                if (!segmentIds.add(segment.id())) throw invalid("工作时段标识不能重复");
                int duration = segment.endMinute() - segment.startMinute();
                if (segment.startMinute() < 0 || segment.startMinute() >= MINUTES_PER_DAY
                        || segment.endMinute() <= segment.startMinute() || segment.endMinute() > MAX_END_MINUTE
                        || duration >= MINUTES_PER_DAY
                        || segment.breakMinutes() < 0 || segment.breakMinutes() >= duration) {
                    throw invalid("工作时段须从当日开始、短于 24 小时，休息时长须小于时段长度");
                }
                if (!COLORS.contains(Objects.toString(segment.color(), ""))) throw invalid("请选择有效的时段颜色");
                String label = text(segment.label(), 24, true, "时段名称");
                long from = cell.date().toEpochDay() * MINUTES_PER_DAY + segment.startMinute();
                intervals.computeIfAbsent(cell.employeeId(), ignored -> new ArrayList<>())
                        .add(new Interval(from, from + duration, cell.date() + " " + label));
                planned += duration - segment.breakMinutes();
                segments.add(new Segment(segment.id(), segment.startMinute(), segment.endMinute(), segment.breakMinutes(), label,
                        segment.color(), text(segment.note(), 120, false, "时段备注")));
            }
            cells.add(new Cell(cell.employeeId(), cell.date(), List.copyOf(cell.shiftIds()), cell.rest(), text(cell.note(), 120, false, "排班备注"), List.copyOf(segments)));
        }
        for (var entry : intervals.entrySet()) {
            var ordered = entry.getValue();
            ordered.sort(Comparator.comparingLong(Interval::start));
            for (int i = 1; i < ordered.size(); i++) {
                if (ordered.get(i).start() < ordered.get(i - 1).end())
                    throw invalid(employees.get(entry.getKey()).name() + "的班次时间重叠：" + ordered.get(i - 1).label() + " 与 " + ordered.get(i).label());
            }
        }
        var content = new Content(List.copyOf(employees.values()), List.copyOf(shifts.values()), List.copyOf(cells), text(value.note(), 500, false, "排班说明"));
        return new Checked(content, cells.size(), planned);
    }

    public Content defaults() {
        return new Content(List.of(), List.of(
                new Shift(UUID.randomUUID().toString(), "早班", "08:00", "16:00", 60, "green"),
                new Shift(UUID.randomUUID().toString(), "中班", "12:00", "20:00", 60, "blue"),
                new Shift(UUID.randomUUID().toString(), "晚班", "16:00", "00:00", 60, "purple")), List.of(), "");
    }

    /** 将早于上班时间的下班时间视为次日，返回扣休息前的完整分钟数。 */
    public static int duration(Shift shift) {
        int from = minutes(shift.startTime()), to = minutes(shift.endTime());
        if (from == to) throw invalid("班次的上下班时间不能相同");
        return to > from ? to - from : MINUTES_PER_DAY - from + to;
    }
    private static int minutes(String value) {
        if (value == null || !value.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]")) throw invalid("班次时间请使用 HH:mm 格式");
        return LocalTime.parse(value).toSecondOfDay() / 60;
    }
    private void id(String value) {
        if (value == null || !value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) throw invalid("员工或班次标识无效");
    }
    private String text(String value, int max, boolean required, String field) {
        String result = value == null ? "" : value.strip();
        if ((required && result.isBlank()) || result.length() > max || result.matches("(?s).*[\\p{Cntrl}].*"))
            throw invalid(field + "请输入" + (required ? " 1–" : "不超过 ") + max + " 个字符，不能包含换行等控制字符");
        return result;
    }
    private static ApiException invalid(String message) { return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE", message); }
}
