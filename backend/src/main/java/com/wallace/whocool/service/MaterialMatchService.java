package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.CatalogPendingMapper;
import com.wallace.whocool.mapper.MaterialMatchMapper;
import com.wallace.whocool.mapper.MaterialMatchMapper.Reference;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.MaterialMatch.Candidate;
import com.wallace.whocool.vo.MaterialMatch.Choice;
import com.wallace.whocool.vo.MaterialMatch.Draft;
import com.wallace.whocool.vo.MaterialMatch.History;
import com.wallace.whocool.vo.MaterialMatch.Preview;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 按正式编码、别名与包装规格提供候选。任何匹配均需人工选择，不改变原始货单。 */
@Service
public class MaterialMatchService {
    private final MaterialMatchMapper mapper;
    private final CatalogPendingMapper pending;
    private final CatalogPendingService drafts;
    private final JsonMapper json;

    public MaterialMatchService(MaterialMatchMapper mapper, CatalogPendingMapper pending,
            CatalogPendingService drafts, JsonMapper json) {
        this.mapper = mapper;
        this.pending = pending;
        this.drafts = drafts;
        this.json = json;
    }

    // 同一优先级内先比较规格，再比较名称。编码和确切名称同时命中不同物料时保留两者。
    private enum MatchType { CODE, NAME, SIMILAR }
    private record Ranked(MatchType type, boolean sameSpec, int similarity, Candidate item) { }

    /** 同一快照读取配送草稿与可选物料，已完成或不是配送规格的草稿不可匹配。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(long id) {
        var draft = mapper.draft(id);
        if (draft == null) throw conflict();
        if (draft.code() == null || draft.code().isBlank() || draft.name() == null || draft.name().isBlank()
                || draft.unit().isBlank()) throw invalid("缺少配送编码、名称或单位，请使用补充资料");
        var items = match(draft, mapper.references());
        return new Preview(draft, items, TrialFingerprint.of(json, List.of(id, draft, items)));
    }

    static List<Candidate> match(Draft draft, List<Reference> rows) {
        String name = CatalogNames.normalize(draft.name());
        var pairs = CatalogNames.pairs(name);
        var groups = rows.stream().collect(Collectors.groupingBy(Reference::code, LinkedHashMap::new, Collectors.toList()));
        var ranked = new ArrayList<Ranked>();
        for (var group : groups.values()) {
            var result = rank(draft, name, pairs, group);
            if (result != null) ranked.add(result);
        }
        // 精确命中时不混入相似名称，避免同系列商品干扰。只有未命中才提供最多五个近似候选。
        boolean fallback = ranked.stream().noneMatch(r -> r.type() != MatchType.SIMILAR);
        return ranked.stream().filter(r -> fallback || r.type() != MatchType.SIMILAR)
                .sorted(Comparator.comparing(Ranked::type)
                        .thenComparing(Ranked::sameSpec, Comparator.reverseOrder())
                        .thenComparing(Comparator.comparingInt(Ranked::similarity).reversed())
                        .thenComparing(r -> r.item().code()))
                .limit(fallback ? 5 : ranked.size()).map(Ranked::item).toList();
    }

    private static Ranked rank(Draft draft, String name, Set<String> pairs, List<Reference> refs) {
        var material = refs.getFirst();
        var reasons = new LinkedHashSet<String>();
        var warnings = new LinkedHashSet<String>();
        var evidence = new LinkedHashSet<String>();
        String standardName = CatalogNames.normalize(material.name());
        boolean direct = draft.materialCode().equals(material.code()) || draft.code().equals(material.code());
        if (draft.materialCode().equals(material.code())) reasons.add("草稿物料编码一致");
        if (draft.code().equals(material.code())) reasons.add("配送编码与物料编码一致");
        boolean code = direct;
        boolean exact = !name.isEmpty() && name.equals(standardName);
        if (exact) reasons.add("物料名称一致");
        int similarity = CatalogNames.similarity(name, pairs, standardName);
        boolean sameSpec = false;
        String spec = specification(draft.specification());
        for (var ref : refs) {
            if (ref.deliveryCode().isEmpty()) continue;
            boolean sameCode = draft.code().equals(ref.deliveryCode());
            String alias = CatalogNames.normalize(ref.alias());
            boolean sameAlias = !name.isEmpty() && name.equals(alias);
            int score = CatalogNames.similarity(name, pairs, alias);
            similarity = Math.max(similarity, score);
            if (sameCode) {
                code = true;
                reasons.add("已有同配送编码");
            }
            if (sameAlias) {
                exact = true;
                reasons.add("正式配送别名一致");
            }
            if (!direct && !sameCode && !sameAlias && !name.equals(standardName) && score < 40) continue;
            String other = specification(ref.specification());
            if (!spec.isEmpty() && !other.isEmpty()) {
                if (spec.equals(other)) sameSpec = true;
                else warnings.add("已有不同包装规格，请核实换算系数");
            }
            if (!ref.deliveryUnit().equals(draft.unit())) warnings.add("配送单位不同，不能沿用原包装数量");
            if (!ref.conversionUnit().isBlank() && MaterialUnits.factor(ref.conversionUnit(), material.unit()) == null) {
                warnings.add("已有规格的换算单位与标准单位不兼容");
            }
            evidence.add(ref.alias() + " · " + ref.deliveryCode() + " · " + ref.specification() + " · 配送单位 " + ref.deliveryUnit());
        }
        // 包装规格本身不能证明物料相同，例如不同饮料均可能是 12 瓶/箱。
        if (!code && !exact && similarity < 40) return null;
        if (!code && !exact) reasons.add("名称或别名相似度 " + similarity + "%");
        if (sameSpec) reasons.add("包装规格一致");
        if (spec.isEmpty()) warnings.add("待完善项缺少规格");
        if (material.unit().isBlank()) warnings.add("缺少物料标准单位，请先维护");
        else if (!draft.conversionUnit().isBlank() && MaterialUnits.factor(draft.conversionUnit(), material.unit()) == null) {
            warnings.add("草稿换算单位与标准单位不兼容");
        } else if (draft.conversionUnit().isBlank() && MaterialUnits.factor(draft.unit(), material.unit()) == null) {
            warnings.add("配送单位不能直接换算，请核实每包装数量");
        }
        MatchType type = code ? MatchType.CODE : exact ? MatchType.NAME : MatchType.SIMILAR;
        return new Ranked(type, sameSpec, similarity, new Candidate(material.code(), material.name(), material.unit(),
                List.copyOf(reasons), List.copyOf(warnings), List.copyOf(evidence)));
    }

    // 保留小数点和层级分隔符，避免把 1.5 千克与 15 千克视为同规格。
    private static String specification(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Z}\\s]", "").replace('×', '*');
    }

    /** 仅传名称、单位、规格与候选依据，不发送货单、用户、供应商及价格。 */
    public Facts facts(Preview preview, String fingerprint) {
        if (!preview.fingerprint().equals(fingerprint)) throw conflict();
        var draft = preview.draft();
        var details = preview.candidates().stream().limit(8).map(item ->
                AnalysisFacts.label(item.name()) + "（" + AnalysisFacts.label(item.unit()) + "）"
                        + String.join("、", item.reasons()) + " " + String.join("、", item.warnings())).toList();
        int risks = (int) preview.candidates().stream().filter(item -> !item.warnings().isEmpty()).count();
        return new Facts("物料匹配 · " + AnalysisFacts.label(draft.name()) + " · " + AnalysisFacts.label(draft.specification())
                + " · " + AnalysisFacts.label(draft.unit()) + "，最多列出前 8 项", "共享物料库",
                List.of(new Metric("候选数", preview.candidates().size()), new Metric("风险候选", risks)), details);
    }

    /** 与普通补齐使用相同锁序。正式规格、确认记录和草稿删除必须同时成功。 */
    @Transactional
    public void confirm(long actor, long id, Choice choice) {
        if (!Boolean.TRUE.equals(choice.confirmed())) throw invalid("请人工核对并确认物料");
        pending.lockPending();
        if (pending.lockDraft(id) == null || mapper.lockMaterial(choice.materialCode()) == null) throw conflict();
        var current = preview(id);
        if (!current.fingerprint().equals(choice.fingerprint())) throw conflict();
        var selected = current.candidates().stream().filter(c -> c.code().equals(choice.materialCode())).findFirst()
                .orElseThrow(() -> invalid("请选择当前候选物料"));
        var unit = choice.unit().strip();
        if (MaterialUnits.factor(unit, selected.unit()) == null) throw invalid("换算单位与物料标准单位不兼容");
        var factor = CatalogAdministrationService.parseDecimal(choice.factor().strip(), "换算系数", true);
        var draft = current.draft();
        var values = java.util.Map.of("delivery_code", draft.code(), "delivery_name", draft.name(),
                "delivery_unit", draft.unit(), "specification", draft.specification(), "material_code", selected.code(),
                "conversion_factor", choice.factor().strip(), "conversion_unit", unit);
        drafts.complete(actor, id, new CatalogAdministrationService.Mutation(null, values, draft.version()));
        String multiple = current.candidates().size() > 1 ? "从 " + current.candidates().size() + " 个候选中选择，" : "";
        var basis = multiple + String.join("、", selected.reasons()) + " " + String.join("、", selected.warnings());
        mapper.record(id, actor, draft, selected, factor, unit, basis.strip());
    }

    /** 只展示已成功转正的最近二十次匹配。 */
    public List<History> recent() {
        return mapper.recent();
    }

    private static ApiException conflict() {
        return new ApiException(HttpStatus.CONFLICT, "CATALOG_CONFLICT", "待完善项或匹配资料已变化，请刷新后重新核对");
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MATCH", message);
    }
}
