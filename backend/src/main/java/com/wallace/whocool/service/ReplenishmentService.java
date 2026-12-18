package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.DemandModels.Conversion;
import com.wallace.whocool.vo.Replenishment.Basis;
import com.wallace.whocool.vo.Replenishment.Input;
import com.wallace.whocool.vo.Replenishment.Item;
import com.wallace.whocool.vo.Replenishment.Line;
import com.wallace.whocool.vo.Replenishment.Pack;
import com.wallace.whocool.vo.Replenishment.Request;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 要货只读试算。用户确认现存和在途，不把历史台账或已收货数量当作实时库存。 */
@Service
public class ReplenishmentService {
    private final SalesRecordService sales;
    private final DemandMapper demand;
    private final JsonMapper json;

    public ReplenishmentService(SalesRecordService sales, DemandMapper demand, JsonMapper json) {
        this.sales = sales;
        this.demand = demand;
        this.json = json;
    }

    /** 总耗用保留原精度用于整包计算，不使用前端展示的日均值反推。 */
    public record Source(Basis basis, Map<String, BigDecimal> totals) { }

    /** 同一快照内读取归属已校验的销售记录、当前配方和配送规格，调用模型前释放连接。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Source source(long owner, long account, String id) {
        var detail = sales.get(owner, account, id);
        var sale = detail.record();
        var usage = detail.usage();
        int days = Math.toIntExact(ChronoUnit.DAYS.between(sale.startDate(), sale.endDate()) + 1);
        int issues = (int) usage.issues().stream().filter(i -> i.quantity().signum() != 0).count();
        var conversions = new HashMap<String, List<Conversion>>();
        for (var option : demand.conversions()) {
            conversions.computeIfAbsent(option.materialCode(), ignored -> new ArrayList<>()).add(option);
        }
        var totals = new LinkedHashMap<String, BigDecimal>();
        var items = new ArrayList<Item>();
        for (var material : usage.materials()) {
            var packs = new ArrayList<Pack>();
            for (var option : conversions.getOrDefault(material.code(), List.of())) {
                var factor = MaterialUnits.factor(option.conversionUnit(), material.unit());
                if (factor == null || option.deliveryUnit() == null || option.deliveryUnit().isBlank()
                        || option.conversionFactor() == null || option.conversionFactor().signum() <= 0) continue;
                packs.add(new Pack(option.deliveryCode(), option.deliveryUnit(), number(option.conversionFactor().multiply(factor))));
            }
            packs.sort(Comparator.comparing(Pack::code));
            var total = material.quantity();
            String daily = issues == 0 && total.signum() >= 0 ? display(total, BigDecimal.valueOf(days)) : null;
            totals.put(material.code(), total);
            items.add(new Item(material.code(), material.name(), material.unit(), daily, packs));
        }
        String period = sale.startDate() + " 至 " + sale.endDate();
        String key = fingerprint(List.of(account, sale.id(), sale.version(), period, issues, usage.categories().size(), items, totals));
        return new Source(new Basis(key, period, days, issues, usage.categories().size(), items), totals);
    }

    // 标识仅用于检测两次试算之间的数据变化，不能替代归属或权限校验。
    private String fingerprint(Object data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(data)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("无法生成试算标识", error);
        }
    }

    /** 每项只能对应一个配送规格，拒绝过期、重复或未列出的物料。 */
    public List<Line> calculate(Source source, Request request) {
        var basis = source.basis();
        if (!basis.fingerprint().equals(request.fingerprint())) {
            throw new ApiException(HttpStatus.CONFLICT, "BASIS_CHANGED", "销售、配方或配送规格已变化，请重新选择销售记录");
        }
        var inputs = new HashMap<String, Input>();
        for (var input : request.rows()) {
            if (inputs.put(input.code(), input) != null) throw invalid();
        }
        if (inputs.size() != basis.items().size()) throw invalid();
        var lines = new ArrayList<Line>();
        for (var item : basis.items()) {
            var input = inputs.get(item.code());
            if (input == null) throw invalid();
            lines.add(line(item, input, source.totals().get(item.code()), basis.days(), request.cycle()));
        }
        return List.copyOf(lines);
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PLAN", "请核对物料和配送规格");
    }

    static Line line(Item item, Input input, BigDecimal total, int days, int cycle) {
        var warnings = new ArrayList<String>();
        Pack pack = input.pack() == null ? null : item.packs().stream()
                .filter(p -> p.code().equals(input.pack())).findFirst().orElseThrow(ReplenishmentService::invalid);
        if (pack == null) warnings.add(item.packs().isEmpty() ? "缺少可换算的配送规格" : "请选择配送规格");
        if (input.stock() == null) warnings.add("缺少现存");
        if (input.transit() == null) warnings.add("缺少在途数量");
        if (input.safety() == null) warnings.add("缺少安全库存");
        if (input.daily() == null && item.daily() == null) warnings.add("请补充预期日耗");
        // 已知到货即过期的包装不能作为可用供给。未知期限仍可试算，但必须提示核实。
        if (Integer.valueOf(0).equals(input.life())) warnings.add("到货即过期，请更换批次");
        boolean incomplete = !warnings.isEmpty();
        if (input.life() == null) warnings.add("到货剩余保质期未知");
        else if (input.life() > 0 && input.life() < cycle) warnings.add("剩余保质期短于配送周期");
        if (incomplete) return new Line(item.code(), null, null, null, null, warnings);

        // 保留分母直到向上取整，避免日均循环小数导致恰好整包时多订一包。
        var divisor = input.daily() == null ? BigDecimal.valueOf(days) : BigDecimal.ONE;
        var daily = input.daily() == null ? total : input.daily();
        var expected = daily.multiply(BigDecimal.valueOf(cycle));
        var available = input.stock().add(input.transit());
        var gap = expected.add(input.safety().subtract(available).multiply(divisor)).max(BigDecimal.ZERO);
        var size = new BigDecimal(pack.size());
        var count = gap.divide(size.multiply(divisor), 0, RoundingMode.CEILING);
        var quantity = size.multiply(count);
        if (count.signum() > 0 && input.life() != null && available.add(quantity).multiply(divisor)
                .compareTo(daily.multiply(BigDecimal.valueOf(input.life()))) > 0) {
            warnings.add("按预期日耗，到期前可能用不完，请复核整包余量");
        }
        return new Line(item.code(), display(expected, divisor), display(gap, divisor), number(count), number(quantity), warnings);
    }

    private static String display(BigDecimal value, BigDecimal divisor) {
        var rounded = value.divide(divisor, 8, RoundingMode.HALF_UP);
        return value.signum() > 0 && rounded.signum() == 0 ? "小于0.00000001" : number(rounded);
    }

    /** 模型只解读有界的复核摘要，无法修改清单、访问配送编码或发起订单。 */
    public Facts facts(Basis basis, int cycle, List<Line> lines) {
        var details = new ArrayList<String>();
        int missing = 0;
        int suggested = 0;
        int flagged = 0;
        for (int index = 0; index < lines.size(); index++) {
            var line = lines.get(index);
            if (line.packs() == null) missing++;
            else if (!"0".equals(line.packs())) suggested++;
            if (!line.warnings().isEmpty()) flagged++;
            if (details.size() >= 12) continue;
            var item = basis.items().get(index);
            String result = line.packs() == null ? "暂不建议" : "周期预期 " + line.expected() + "，缺口 " + line.gap()
                    + "，建议 " + line.packs() + " 个配送包装，共 " + line.quantity() + label(item.unit());
            details.add(label(item.name()) + "（" + label(item.unit()) + "）" + result + " " + String.join("、", line.warnings()));
        }
        return new Facts("智能要货建议 · 仅供人工复核，最多列出前 12 项", basis.period(),
                List.of(new Metric("配送周期天数", cycle), new Metric("建议补货", suggested), new Metric("缺输入", missing),
                        new Metric("需复核", flagged), new Metric("配方待核行", basis.issues()),
                        new Metric("分类直计组", basis.categories())), details);
    }
}
