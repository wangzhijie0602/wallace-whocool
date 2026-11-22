package com.wallace.whocool.service;

import static com.wallace.whocool.vo.WorkHoursModels.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Component;

/** 与工作时长计算目录中的配对、逐对舍入、夜宵和三薪规则保持一致。 */
@Component
public class WorkHoursCalculator {
    private static final String RULE_VERSION = "attendance-v1";
    private static final int SECONDS_PER_HOUR = 3_600;
    private static final int NIGHT_END_HOUR = 6;
    private static final int SUBSIDY_THRESHOLD_HOURS = 4;
    private static final int DEFAULT_SUBSIDY_PER_DAY = 3;

    private record Group(Person employee, LocalDate date) { }
    private static final Comparator<Person> PEOPLE = Comparator.comparing(Person::name)
            .thenComparing(Person::userId).thenComparing(Person::department);

    /**
     * 按考勤日期配对打卡。夜宵归原考勤日期，三薪按指定自然日截取跨夜时段。
     * 补贴金额保存默认标准的快照，用户设置的补贴标准在查看时单独使用。
     */
    public Calculation calculate(List<Punch> punches, List<LocalDate> tripleDates) {
        var dates = punches.stream().map(Punch::attendanceDate).distinct().sorted().toList();
        var people = punches.stream().map(Punch::employee).distinct().sorted(PEOPLE).toList();
        var groups = new TreeMap<Group, List<LocalDateTime>>(Comparator.comparing(Group::employee, PEOPLE).thenComparing(Group::date));
        for (var punch : punches) groups.computeIfAbsent(new Group(punch.employee(), punch.attendanceDate()), key -> new ArrayList<>()).add(punch.punchTime());
        var daily = new ArrayList<Daily>();
        var pairs = new ArrayList<Pair>();
        var anomalies = new ArrayList<Anomaly>();
        var nightSegments = new HashMap<Group, List<Segment>>();
        for (var entry : groups.entrySet()) {
            var key = entry.getKey();
            var times = entry.getValue();
            times.sort(Comparator.naturalOrder());
            double rawHours = 0;
            for (int i = 0; i + 1 < times.size(); i += 2) {
                var start = times.get(i);
                var end = times.get(i + 1);
                double hours = rounded(seconds(start, end) / (double) SECONDS_PER_HOUR);
                rawHours += hours;
                pairs.add(new Pair(key.employee(), key.date(), i / 2 + 1, start, end, hours));
                for (var day = start.toLocalDate(); !day.isAfter(end.toLocalDate()); day = day.plusDays(1)) {
                    var segment = overlap(start, end, day.atStartOfDay(), day.atTime(NIGHT_END_HOUR, 0));
                    if (segment != null) nightSegments.computeIfAbsent(key, ignored -> new ArrayList<>()).add(segment);
                }
            }
            rawHours = rounded(rawHours);
            daily.add(new Daily(key.employee(), key.date(), times.size(), times.size() / 2, rawHours,
                    floorHalf(rawHours), rawHours >= SUBSIDY_THRESHOLD_HOURS ? 1 : 0, List.copyOf(times)));
            if (times.size() % 2 == 1) anomalies.add(new Anomaly(key.employee(), key.date(), times.getLast(), List.copyOf(times)));
        }
        var night = new ArrayList<Window>();
        var triple = new ArrayList<Window>();
        var totals = new ArrayList<EmployeeTotal>();
        var employeePairs = new HashMap<Person, List<Pair>>();
        pairs.forEach(pair -> employeePairs.computeIfAbsent(pair.employee(), ignored -> new ArrayList<>()).add(pair));
        var employeeDaily = new HashMap<Person, List<Daily>>();
        daily.forEach(day -> employeeDaily.computeIfAbsent(day.employee(), ignored -> new ArrayList<>()).add(day));
        for (var person : people) {
            double nightHours = 0, tripleHours = 0;
            for (var date : dates) {
                var segments = nightSegments.getOrDefault(new Group(person, date), List.of());
                var window = window(person, date, segments, true);
                night.add(window);
                nightHours += window.hours();
            }
            for (var date : tripleDates) {
                var segments = new ArrayList<Segment>();
                for (var pair : employeePairs.getOrDefault(person, List.of())) {
                    var segment = overlap(pair.start(), pair.end(), date.atStartOfDay(), date.plusDays(1).atStartOfDay());
                    if (segment != null) segments.add(segment);
                }
                var window = window(person, date, segments, false);
                triple.add(window);
                tripleHours += window.hours();
            }
            var employeeDays = employeeDaily.get(person);
            var subsidyDates = employeeDays.stream().filter(day -> day.subsidyDays() == 1).map(Daily::date).toList();
            totals.add(new EmployeeTotal(person, employeeDays.stream().mapToDouble(Daily::hours).sum(),
                    nightHours, tripleHours, subsidyDates.size(), subsidyDates.size() * DEFAULT_SUBSIDY_PER_DAY,
                    subsidyDates));
        }
        return new Calculation(RULE_VERSION, dates, List.copyOf(tripleDates), totals, daily, night, triple,
                pairs, anomalies, List.copyOf(punches));
    }

    private Window window(Person person, LocalDate date, List<Segment> segments, boolean perSegmentHours) {
        double value = 0;
        // 夜宵逐段累加浮点小时，三薪先累加秒。保留两种路径各自的历史舍入边界。
        for (var segment : segments) {
            long durationSeconds = seconds(segment.start(), segment.end());
            value += perSegmentHours ? durationSeconds / (double) SECONDS_PER_HOUR : durationSeconds;
        }
        double raw = rounded(perSegmentHours ? value : value / SECONDS_PER_HOUR);
        return new Window(person, date, raw, floorHalf(raw), List.copyOf(segments));
    }
    private Segment overlap(LocalDateTime start, LocalDateTime end, LocalDateTime left, LocalDateTime right) {
        var a = start.isAfter(left) ? start : left;
        var b = end.isBefore(right) ? end : right;
        return a.isBefore(b) ? new Segment(a, b) : null;
    }
    private long seconds(LocalDateTime start, LocalDateTime end) { return Duration.between(start, end).getSeconds(); }
    // Python round(float, 2) 对实际二进制浮点数执行偶数舍入，先转精确十进制以保留边界行为。
    private double rounded(double value) { return new BigDecimal(value).setScale(2, RoundingMode.HALF_EVEN).doubleValue(); }
    private double floorHalf(double value) { return Math.floor(value * 2) / 2; }
}
