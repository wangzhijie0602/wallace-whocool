package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.DailyReportMapper;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 日报只读已保存的单日数据。模型调用在数据库快照事务结束后进行。 */
@Service
public class DailyReportService {
    static final List<String> MODULES = List.of("sales", "demand", "scrap", "inventory");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int EXAMPLES = 5;

    /** 时间为空时按状态区分无权限和无单日记录；明细仅含脱敏数量。 */
    public record Section(String module, String title, String status, OffsetDateTime dataTime, List<String> lines) { }

    /** 独立存入后台任务结果，不携带单据、价格、账号或会话上下文。 */
    public record Report(LocalDate day, OffsetDateTime generatedAt, List<Section> sections,
                         String analysis, String notice) { }

    private final AccessMapper access;
    private final DailyReportMapper mapper;
    private final SalesRecordMapper salesMapper;
    private final SalesRecordService sales;
    private final DemandRecordService demand;
    private final ScrapRecordService scrap;
    private final InventoryService inventory;
    private final AnalysisService analysis;
    private final TransactionTemplate read;

    public DailyReportService(AccessMapper access, DailyReportMapper mapper, SalesRecordMapper salesMapper,
            SalesRecordService sales, DemandRecordService demand, ScrapRecordService scrap,
            InventoryService inventory, AnalysisService analysis, PlatformTransactionManager manager) {
        this.access = access;
        this.mapper = mapper;
        this.salesMapper = salesMapper;
        this.sales = sales;
        this.demand = demand;
        this.scrap = scrap;
        this.inventory = inventory;
        this.analysis = analysis;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    static boolean allowed(List<String> permissions) {
        return permissions.contains("ai:use") && MODULES.stream().anyMatch(m -> permissions.contains(m + ":access"));
    }

    /** 生成时按模块过滤。完全缺数时不扣模型额度；模型故障仍返回本地日报。 */
    public Report generate(long owner, long account, LocalDate day) {
        var sections = read.execute(tx -> snapshot(owner, account, day));
        var metrics = new ArrayList<Metric>();
        var details = new ArrayList<String>();
        for (var section : sections) {
            if ("DENIED".equals(section.status())) continue;
            metrics.add(new Metric(section.module(), section.dataTime() == null ? 0 : 1));
            details.add(section.title() + "：" + (section.dataTime() == null ? "缺少单日记录"
                    : section.dataTime() + " " + String.join("；", section.lines())));
        }
        if (metrics.stream().noneMatch(m -> m.value() == 1)) {
            return new Report(day, OffsetDateTime.now(SHANGHAI), sections, "", "没有可用的单日记录，未调用模型。");
        }
        var facts = new Facts("经营日报 · 仅已保存单日记录", day.toString(), metrics, details);
        var report = analysis.generate(new Scope(owner, account, "daily"), facts,
                "概括当天各模块数据，按优先级列出需要核对的事项。", List.of());
        return new Report(day, OffsetDateTime.now(SHANGHAI), sections, report.analysis(), report.notice());
    }

    /** 旧解读可能引用多个模块。任一已读取模块撤权后，整份旧报告禁止读取。 */
    public static boolean readable(Report report, List<String> permissions) {
        return allowed(permissions) && report.sections().stream().allMatch(section ->
                "DENIED".equals(section.status()) || permissions.contains(section.module() + ":access"));
    }

    private List<Section> snapshot(long owner, long account, LocalDate day) {
        var permissions = access.findUserPermissions(owner);
        if (!allowed(permissions)) throw new ApiException(HttpStatus.FORBIDDEN, "DAILY_FORBIDDEN", "没有日报权限");
        return List.of(
                section(permissions, "sales", "销售", () -> sales(owner, account, day)),
                section(permissions, "demand", "进货", () -> demand(owner, account, day)),
                section(permissions, "scrap", "报废", () -> scrap(owner, account, day)),
                section(permissions, "inventory", "盘点", () -> inventory(owner, account, day)));
    }

    private record Data(OffsetDateTime time, List<String> lines) { }

    private Section section(List<String> permissions, String module, String title, Supplier<Data> load) {
        if (!permissions.contains(module + ":access")) return new Section(module, title, "DENIED", null, List.of());
        var data = load.get();
        if (data == null) return new Section(module, title, "MISSING", null, List.of());
        return new Section(module, title, "READY", data.time().atZoneSameInstant(SHANGHAI).toOffsetDateTime(), data.lines());
    }

    private Data sales(long owner, long account, LocalDate day) {
        var id = salesMapper.latestPeriod(owner, account, day, day);
        if (id == null) return null;
        var saved = salesMapper.detail(owner, account, id);
        var rows = sales.analysisRows(saved);
        BigDecimal positive = BigDecimal.ZERO;
        BigDecimal returns = BigDecimal.ZERO;
        for (var row : rows) {
            if (row.quantity().signum() < 0) returns = returns.add(row.quantity());
            else positive = positive.add(row.quantity());
        }
        return new Data(saved.fetchedAt(), List.of(rows.isEmpty() ? "空报表，无销售" : "销售明细 " + rows.size() + " 行",
                "正向 " + number(positive) + "，退货 " + number(returns) + "，净销量 " + number(positive.add(returns))));
    }

    private Data demand(long owner, long account, LocalDate day) {
        var source = mapper.demand(owner, account, day);
        if (source == null) return null;
        var summary = demand.get(owner, account, Long.parseLong(source.id())).summary();
        var lines = new ArrayList<String>();
        lines.add("货单 " + summary.orderCount() + " 张，配送明细 " + summary.lineCount() + " 行，标准物料 "
                + summary.stock().size() + " 项，未匹配或缺量 " + summary.goods().stream()
                .filter(g -> g.mapping() == null || g.mapping().quantity() == null).count() + " 项");
        summary.stock().stream().limit(EXAMPLES).forEach(item -> lines.add(label(item.name()) + " "
                + (item.quantity() == null || item.issueLines() > 0 ? "数量待核" : number(item.quantity()) + label(item.unit()))));
        return new Data(source.time(), lines);
    }

    private Data scrap(long owner, long account, LocalDate day) {
        var source = mapper.scrap(owner, account, day);
        if (source == null) return null;
        var summary = scrap.get(owner, account, Long.parseLong(source.id()));
        var lines = new ArrayList<String>();
        long approved = summary.sources().stream().filter(s -> "督导审批通过".equals(s.info().status())).count();
        lines.add("共 " + summary.billCount() + " 单，督导审批通过 " + approved + " 单，以下数量含待审批单据");
        summary.goods().stream().limit(EXAMPLES).forEach(item -> lines.add(
                label(item.name()) + " " + number(item.quantity()) + label(item.unit())));
        return new Data(source.time(), lines);
    }

    private Data inventory(long owner, long account, LocalDate day) {
        var source = mapper.inventory(owner, account, day);
        if (source == null) return null;
        var facts = AnalysisFacts.inventory(inventory.quantityLedger(owner, account, source.id()));
        var lines = new ArrayList<String>();
        for (var metric : facts.metrics()) lines.add(metric.label() + " " + metric.value() + " 行");
        return new Data(source.time(), lines);
    }
}
