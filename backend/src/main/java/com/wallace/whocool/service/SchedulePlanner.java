package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.ScheduleModels.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 按上班归属日补空位，已有安排只读。候选人必须明确确认整个班次可用。 */
@Component
public class SchedulePlanner {
    /** 岗位和班次共同确定需求，人数包含已排同模板的人。 */
    public record Need(String position, String shiftId, int count, List<String> available) { }
    /** 休息间隔以分钟计，班内休息不抵扣班间间隔。 */
    public record Request(Long version, LocalDate date, Integer restMinutes, List<Need> needs, boolean explain) { }
    /** 各项与请求顺序对应。其他班次占用的可用员工仍计入 eligible。 */
    public record Coverage(int existing, int occupied, int blocked, int eligible, int assigned, int missing) { }
    /** 只返回增量，不包含发布指令。 */
    public record Draft(List<Cell> additions, List<Coverage> coverage) { }
    private record Window(long start, long end) { }
    private record Pool(int existing, int occupied, int blocked, List<String> candidates) { }

    private final ScheduleRules rules;

    public SchedulePlanner(ScheduleRules rules) {
        this.rules = rules;
    }

    /** 根据当前版本重新计算，跨日冲突检查同时包含手工时段。 */
    public Draft plan(Detail detail, Request request) {
        var record = detail.record();
        if (!"DRAFT".equals(record.status()) || !Objects.equals(request.version(), record.version())) {
            throw new ApiException(HttpStatus.CONFLICT, "SCHEDULE_CHANGED", "排班已更新或发布，请刷新草稿");
        }
        var day = request.date();
        if (day == null || day.isBefore(record.startDate()) || day.isAfter(record.endDate())
                || request.restMinutes() == null || request.restMinutes() < 0 || request.restMinutes() > 1440
                || request.needs() == null || request.needs().isEmpty() || request.needs().size() > 200) {
            throw invalid();
        }
        var content = detail.content();
        var employees = new LinkedHashMap<String, Employee>();
        content.employees().forEach(e -> employees.put(e.id(), e));
        var shifts = new HashMap<String, Shift>();
        content.shifts().forEach(s -> shifts.put(s.id(), s));
        var roster = new HashMap<String, Map<LocalDate, Cell>>();
        for (var cell : content.cells()) {
            roster.computeIfAbsent(cell.employeeId(), k -> new HashMap<>()).put(cell.date(), cell);
        }
        var seen = new HashSet<List<String>>();
        var pools = new ArrayList<Pool>();
        for (var need : request.needs()) {
            if (need == null || need.position() == null || !shifts.containsKey(need.shiftId())
                    || need.count() < 1 || need.count() > 200 || need.available() == null
                    || need.available().size() > employees.size()
                    || !seen.add(List.of(need.position(), need.shiftId()))) throw invalid();
            var pool = pool(need, request, employees, roster, shifts);
            pools.add(pool);
        }

        var assignments = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pools.size(); i++) {
            int vacancies = request.needs().get(i).count() - pools.get(i).existing();
            for (int n = 0; n < vacancies; n++) {
                if (!assign(i, pools, assignments, new HashSet<>())) break;
            }
        }
        var additions = new ArrayList<Cell>();
        int[] counts = new int[pools.size()];
        assignments.forEach((employee, index) -> {
            counts[index]++;
            additions.add(new Cell(employee, day, List.of(request.needs().get(index).shiftId()), false, ""));
        });
        var merged = new ArrayList<>(content.cells());
        merged.addAll(additions);
        rules.check(record.startDate(), record.endDate(), new Content(content.employees(), content.shifts(), merged, content.note()));
        var coverage = new ArrayList<Coverage>();
        for (int i = 0; i < pools.size(); i++) {
            var p = pools.get(i);
            coverage.add(new Coverage(p.existing(), p.occupied(), p.blocked(), p.candidates().size(), counts[i],
                    Math.max(0, request.needs().get(i).count() - p.existing() - counts[i])));
        }
        return new Draft(additions, coverage);
    }

    private Pool pool(Need need, Request request, Map<String, Employee> employees,
            Map<String, Map<LocalDate, Cell>> roster, Map<String, Shift> shifts) {
        var available = new HashSet<>(need.available());
        if (available.size() != need.available().size()) throw invalid();
        var candidates = new ArrayList<String>();
        var window = window(shifts.get(need.shiftId()), 0);
        int existing = 0, occupied = 0, blocked = 0;
        for (var employee : employees.values()) {
            if (!need.position().equals(employee.position())) continue;
            var cells = roster.getOrDefault(employee.id(), Map.of());
            var current = cells.get(request.date());
            boolean selected = available.remove(employee.id());
            if (current != null && current.shiftIds().contains(need.shiftId())) existing++;
            else if (selected) {
                if (current != null) occupied++;
                else if (conflict(window, cells, request, shifts)) blocked++;
                else candidates.add(employee.id());
            }
        }
        if (!available.isEmpty()) throw invalid();
        return new Pool(existing, occupied, blocked, candidates);
    }

    // 通过增广路径把可换班的人让给选择较少的需求，每人当天最多新增一班。
    private boolean assign(int index, List<Pool> pools, Map<String, Integer> assigned, Set<String> visited) {
        for (var id : pools.get(index).candidates()) {
            if (!visited.add(id)) continue;
            var previous = assigned.get(id);
            if (previous == null || (previous != index && assign(previous, pools, assigned, visited))) {
                assigned.put(id, index);
                return true;
            }
        }
        return false;
    }

    // 每段工作短于 24 小时，间隔上限 24 小时，最远只可能与前后两天发生冲突。
    private boolean conflict(Window target, Map<LocalDate, Cell> cells, Request request, Map<String, Shift> shifts) {
        for (int d = -2; d <= 2; d++) {
            var cell = cells.get(request.date().plusDays(d));
            if (cell == null) continue;
            int offset = d * 1440;
            if (cell.rest() && d == 1 && target.end() > offset) return true;
            for (var id : cell.shiftIds()) {
                if (tooClose(target, window(shifts.get(id), offset), request.restMinutes())) return true;
            }
            for (var segment : cell.segments()) {
                var span = new Window(offset + segment.startMinute(), offset + segment.endMinute());
                if (tooClose(target, span, request.restMinutes())) return true;
            }
        }
        return false;
    }

    private static Window window(Shift shift, int offset) {
        long start = offset + LocalTime.parse(shift.startTime()).toSecondOfDay() / 60;
        return new Window(start, start + ScheduleRules.duration(shift));
    }

    private static boolean tooClose(Window a, Window b, int rest) {
        return a.start() < b.end() + rest && b.start() < a.end() + rest;
    }

    /** 模型只接收汇总数和日期，禁止传入姓名、工号、岗位文本及排班备注。 */
    public Facts facts(Request request, Draft draft) {
        return new Facts("排班草案复核", request.date().toString(), List.of(
                new Metric("岗位班次组合", draft.coverage().size()),
                new Metric("班间休息分钟", request.restMinutes()),
                new Metric("新增安排", draft.additions().size()),
                new Metric("缺口", draft.coverage().stream().mapToInt(Coverage::missing).sum()),
                new Metric("休息或跨日冲突人次", draft.coverage().stream().mapToInt(Coverage::blocked).sum()),
                new Metric("当日已占用人次", draft.coverage().stream().mapToInt(Coverage::occupied).sum())),
                List.of("只补空白，每人当天最多新增一班。冲突人次可重复，不能视为人数。"));
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PLAN", "请检查日期、休息间隔、岗位、可用员工及重复班次");
    }
}
