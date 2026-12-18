package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.ScheduleModels;
import com.wallace.whocool.vo.WorkHoursModels.Calculation;
import com.wallace.whocool.vo.WorkHoursModels.Daily;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 仅在本地按工号核对。对外结果不包含任何人员字段、备注、薪资或原始时间点。 */
final class WorkEfficiencyAnalysis {
    private WorkEfficiencyAnalysis() { }

    private record Key(String number, LocalDate date) { }

    static Facts summarize(Calculation data, ScheduleModels.Content schedule, boolean salesRequested,
            BigDecimal net, LocalDate today) {
        var start = data.dates().getFirst();
        var end = data.dates().getLast();
        var metrics = new ArrayList<Metric>();
        var lines = new ArrayList<String>();
        var hours = BigDecimal.ZERO;
        var days = new TreeMap<LocalDate, BigDecimal>();
        var actual = new HashMap<Key, Daily>();
        var ids = new HashSet<String>();
        var ambiguous = new HashSet<String>();
        var departments = new HashSet<String>();
        for (var total : data.employees()) {
            var person = total.employee();
            if (person.userId().isBlank() || !ids.add(person.userId())) ambiguous.add(person.userId());
            departments.add(person.department().strip());
        }
        for (var day : data.daily()) {
            var value = BigDecimal.valueOf(day.rawHours());
            hours = hours.add(value);
            days.merge(day.date(), value, BigDecimal::add);
            actual.put(new Key(day.employee().userId(), day.date()), day);
        }
        int gaps = Math.toIntExact(ChronoUnit.DAYS.between(start, end) + 1 - days.size());
        int zero = (int) days.values().stream().filter(h -> h.signum() == 0).count();
        // 考勤日期可能由导入者手填。跨夜允许在次日结束，错日或过长的配对不能用作人效分母。
        int invalidPairs = (int) data.pairs().stream().filter(p -> !p.start().toLocalDate().equals(p.date())
                || !p.end().isAfter(p.start()) || !p.end().isBefore(p.start().plusDays(1))).count();
        int overnight = (int) data.pairs().stream().filter(p -> !p.start().toLocalDate().equals(p.end().toLocalDate())).count();
        metrics.add(new Metric("考勤人数", data.employees().size()));
        metrics.add(new Metric("考勤天数", days.size()));
        metrics.add(new Metric("缺记录天数", gaps));
        metrics.add(new Metric("零工时天数", zero));
        metrics.add(new Metric("跨日打卡对", overnight));
        if (invalidPairs > 0) {
            metrics.add(new Metric("时段异常对", invalidPairs));
            lines.add("存在归属日与上班日不符、时长为零或达到 24 小时的打卡对，请核对原件。");
        }
        metrics.add(new Metric("未配对人日", data.anomalies().size()));
        lines.add("配对工时 " + number(hours) + " 小时，按考勤日期归属跨夜时段，不做计薪取整。");
        if (gaps > 0) lines.add("期间存在整日无记录，不能推断当天无人出勤。");
        if (!data.anomalies().isEmpty()) lines.add("存在落单打卡，工时仅计完整打卡对，请核对考勤原件。");
        if (schedule != null) compare(schedule, start, end, ids, ambiguous, actual, hours, metrics, lines);
        String reason = null;
        if (!salesRequested) reason = "未确认同店完整考勤与销售范围";
        else if (!end.isBefore(today)) reason = "考勤期间尚未结束";
        else if (departments.size() != 1 || departments.contains("")) reason = "考勤跨部门或缺少部门";
        else if (!ambiguous.isEmpty()) reason = "考勤标识缺失或重复";
        else if (hours.signum() <= 0 || zero > 0) reason = "存在零工时日";
        else if (invalidPairs > 0) reason = "打卡时段异常";
        else if (gaps > 0 || !data.anomalies().isEmpty()) reason = "缺少日期或打卡未配对";
        else if (net == null) reason = "没有完整同期的非空销售记录，请在期间结束后获取销售原件";
        if (reason != null) {
            lines.add("不计算人效，" + reason + "。");
        } else {
            lines.add("同期净销量 " + number(net) + "，含退货。人效 " + number(net.divide(hours, 2, RoundingMode.HALF_UP))
                    + " 件/工时，按净销量除以配对工时计算。");
        }
        return new Facts("工时与人效分析", start + " 至 " + end, metrics, lines);
    }

    // 班次和手工时段均按上班归属日计一次，休息分钟只从计划工时扣除。
    private static void compare(ScheduleModels.Content content, LocalDate start, LocalDate end,
            Set<String> ids, Set<String> ambiguous, Map<Key, Daily> actual, BigDecimal hours,
            List<Metric> metrics, List<String> lines) {
        var numbers = new HashMap<String, String>();
        content.employees().forEach(e -> numbers.put(e.id(), e.number()));
        var minutes = new HashMap<String, Integer>();
        content.shifts().forEach(s -> minutes.put(s.id(), ScheduleRules.duration(s) - s.breakMinutes()));
        int planned = 0, missing = 0, unknown = 0, incomplete = 0, worked = 0, offPlan = 0;
        var plannedDays = new HashSet<Key>();
        for (var cell : content.cells()) {
            if (cell.rest() || cell.date().isBefore(start) || cell.date().isAfter(end)) continue;
            for (var id : cell.shiftIds()) planned += minutes.get(id);
            for (var s : cell.segments()) planned += s.endMinute() - s.startMinute() - s.breakMinutes();
            var key = new Key(numbers.get(cell.employeeId()), cell.date());
            plannedDays.add(key);
            var day = actual.get(key);
            if (!ids.contains(key.number()) || ambiguous.contains(key.number())) unknown++;
            else if (day == null) missing++;
            else if (day.punchCount() % 2 != 0 || day.rawHours() <= 0) incomplete++;
            else worked++;
        }
        for (var entry : actual.entrySet()) {
            if (!ambiguous.contains(entry.getKey().number()) && entry.getValue().rawHours() > 0
                    && !plannedDays.contains(entry.getKey())) offPlan++;
        }
        metrics.add(new Metric("排班人日", worked + missing + incomplete + unknown));
        metrics.add(new Metric("已配对出勤人日", worked));
        metrics.add(new Metric("排班无打卡人日", missing));
        metrics.add(new Metric("打卡待核对人日", incomplete));
        metrics.add(new Metric("工号未匹配人日", unknown));
        metrics.add(new Metric("未匹配排班的出勤人日", offPlan));
        var plan = BigDecimal.valueOf(planned).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
        lines.add("同期计划 " + number(plan) + " 小时（已扣班内休息），全表配对工时减计划 " + number(hours.subtract(plan)) + " 小时。");
        lines.add("仅按工号与考勤 UserId 完全一致核对。无打卡可能是缺勤、请假或漏录，未匹配和异常打卡另列，均需人工确认。");
    }
}
