package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper.Row;
import com.wallace.whocool.service.OperatingAlertSamples.Item;
import com.wallace.whocool.service.OperatingAlertSamples.Sample;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.OperatingAlerts.Alert;
import com.wallace.whocool.vo.OperatingAlerts.Evidence;
import com.wallace.whocool.vo.OperatingAlerts.Section;
import com.wallace.whocool.vo.OperatingAlerts.Source;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class OperatingAlertService {
    private final OperatingAlertMapper mapper;
    private final OperatingAlertSamples samples;
    private final ManyibaoAccountMapper accounts;
    private final AccessMapper access;
    private final JsonMapper json;

    public OperatingAlertService(OperatingAlertMapper mapper, OperatingAlertSamples samples,
            ManyibaoAccountMapper accounts, AccessMapper access, JsonMapper json) {
        this.mapper = mapper;
        this.samples = samples;
        this.accounts = accounts;
        this.access = access;
        this.json = json;
    }

    /** 同店扫描与误报反馈共用账号行锁，避免并发首次扫描重复插入。事务内不调用模型。 */
    @Transactional
    public List<Section> scan(long owner, long account) {
        if (accounts.lock(owner, account) == null) throw DemandService.missing();
        var permissions = access.findUserPermissions(owner);
        var today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var sections = new ArrayList<Section>();
        for (var rule : OperatingAlertRules.values()) {
            if (rule.allowed(permissions)) sections.add(section(owner, account, rule, today));
        }
        if (sections.isEmpty()) throw forbidden();
        return sections;
    }

    private Section section(long owner, long account, OperatingAlertRules rule, LocalDate today) {
        var series = samples.load(owner, account, rule, today);
        var pending = new HashMap<String, Row>();
        mapper.list(owner, account, rule.module).forEach(row -> pending.put(row.itemKey(), row));
        var alerts = new ArrayList<Alert>();
        int comparable = 0;
        var current = series.isEmpty() ? null : series.getFirst();
        if (current != null) {
            for (var item : current.values().keySet()) {
                var history = series.stream().skip(1).filter(s -> s.values().containsKey(item)).toList();
                var median = OperatingAlertRules.median(history.stream().map(s -> s.values().get(item).amount()).toList());
                if (median == null) continue;
                String key = TrialFingerprint.of(json, item);
                var old = pending.get(key);
                // 删除较新的原件后，不能让更早的记录覆盖最新一次核查结论。
                if (old != null && current.period().endDate().isBefore(old.lastDay())) continue;
                comparable++;
                pending.remove(key);
                var value = current.values().get(item);
                String direction = rule.direction(value.amount(), median);
                if ("NORMAL".equals(direction) && old == null) continue;
                String unit = switch (rule) {
                    case SCRAP -> "%";
                    case DEMAND -> "元/" + label(item.unit());
                    default -> label(item.unit());
                };
                var evidence = new Evidence(label(value.name()), label(item.code()), unit, number(median),
                        source(current, item), history.stream().map(s -> source(s, item)).toList());
                var row = merge(owner, account, rule, key, old, direction, evidence);
                alerts.add(view(row, true, rule, evidence));
            }
        }
        for (var row : pending.values()) {
            if (!"RECOVERED".equals(row.state())) alerts.add(view(row, false, rule, evidence(row)));
        }
        alerts.sort(Comparator.comparing(Alert::state).thenComparing(Alert::firstDay, Comparator.reverseOrder())
                .thenComparing(Alert::id));
        return new Section(rule.module, rule.title, rule.rule, current == null ? null : current.period().endDate(),
                Math.max(0, series.size() - 1), comparable, current == null ? 0 : current.values().size(), alerts);
    }

    private static Source source(Sample sample, Item item) {
        var p = sample.period();
        return new Source(p.id(), p.startDate(), p.endDate(), sample.salesId(), number(sample.values().get(item).amount()));
    }

    private static Alert view(Row row, boolean fresh, OperatingAlertRules rule, Evidence evidence) {
        return new Alert(row.id(), row.version(), row.state(), row.direction(), row.firstDay(), fresh, rule.check, evidence);
    }

    // 同向连续异常沿用首次日期与误报决定。恢复或反向后再次触发，重新交给用户核查。
    private Row merge(long owner, long account, OperatingAlertRules rule, String key, Row old,
            String direction, Evidence live) {
        boolean same = old != null && old.direction().equals(direction);
        String state = "NORMAL".equals(direction) ? "RECOVERED" : same ? old.state() : "ACTIVE";
        var saved = rule == OperatingAlertRules.DEMAND
                ? new Evidence(live.name(), live.code(), live.unit(), null, hidePrice(live.current()),
                        live.history().stream().map(OperatingAlertService::hidePrice).toList()) : live;
        if (same && evidence(old).equals(saved)) return old;
        var day = live.current().end();
        var row = new Row(old == null ? UUID.randomUUID() : old.id(), rule.module, key, state,
                same || "RECOVERED".equals(state) ? old.firstDay() : day, day, direction,
                json.writeValueAsString(saved), old == null ? 0 : old.version() + 1);
        if (old == null) mapper.insert(owner, account, row);
        else if (mapper.change(owner, account, row, old.version()) != 1) throw conflict();
        return row;
    }

    private static Source hidePrice(Source source) {
        return new Source(source.id(), source.start(), source.end(), source.salesId(), null);
    }

    private Evidence evidence(Row row) {
        return json.readValue(row.evidence(), Evidence.class);
    }

    /** 只能变更本店未恢复的预警，旧窗口必须先刷新。 */
    @Transactional
    public void feedback(long owner, long account, UUID id, long version, boolean dismiss) {
        if (accounts.lock(owner, account) == null) throw DemandService.missing();
        var row = checked(owner, account, id, version);
        var next = new Row(id, row.module(), row.itemKey(), dismiss ? "DISMISSED" : "ACTIVE",
                row.firstDay(), row.lastDay(), row.direction(), row.evidence(), version + 1);
        if (!row.state().equals(next.state()) && mapper.change(owner, account, next, version) != 1) throw conflict();
    }

    /** 解读只使用后端核查事实。进价只传方向，不传原件标识、名称、编码和价格。 */
    public Facts facts(long owner, long account, UUID id, long version) {
        var row = checked(owner, account, id, version);
        if (!"ACTIVE".equals(row.state())) throw conflict();
        var rule = OperatingAlertRules.of(row.module());
        var e = evidence(row);
        var details = new ArrayList<>(List.of(rule.rule, rule.check, "HIGH".equals(row.direction()) ? "偏高" : "偏低"));
        if (rule != OperatingAlertRules.DEMAND) {
            details.add("本期 " + e.current().value() + "，历史中位数 " + e.baseline());
        }
        return new Facts("经营预警 · " + rule.title, e.current().start() + " 至 " + row.lastDay(),
                List.of(new Metric(rule.module, e.history().size())), details);
    }

    private Row checked(long owner, long account, UUID id, long version) {
        var row = mapper.find(owner, account, id);
        if (row == null) throw new ApiException(HttpStatus.NOT_FOUND, "ALERT_NOT_FOUND", "预警不存在");
        if (!OperatingAlertRules.of(row.module()).allowed(access.findUserPermissions(owner))) throw forbidden();
        if (row.version() != version || "RECOVERED".equals(row.state())) throw conflict();
        return row;
    }

    private static ApiException conflict() {
        return new ApiException(HttpStatus.CONFLICT, "ALERT_CHANGED", "预警已变化，请刷新后重试");
    }

    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "ALERT_FORBIDDEN", "没有对应预警的查看权限");
    }
}
