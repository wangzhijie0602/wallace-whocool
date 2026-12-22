package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.CatalogRecipeMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 只为缺配方商品提供真实配方候选。任何模型输出都不能成为写入参数。 */
@Service
public class RecipeSuggestionService {
    private final CatalogRecipeMapper mapper;
    private final CatalogRecipeService recipes;
    private final JsonMapper json;

    public RecipeSuggestionService(CatalogRecipeMapper mapper, CatalogRecipeService recipes, JsonMapper json) {
        this.mapper = mapper;
        this.recipes = recipes;
        this.json = json;
    }

    /** 参考商品的物料行标识只用于核对，保存到目标时生成全新标识。 */
    public record Candidate(String code, String name, String version, int similarity, List<Map<String, String>> lines) { }
    /** 目标与有序候选共享一个快照标识。 */
    public record Preview(String name, String version, String fingerprint, List<Candidate> candidates) { }
    /** 只允许从选定来源勾选条目并修改正用量。 */
    public record Selection(@NotBlank String id, @NotBlank String quantity) { }
    /** 人工确认时回传两份配方版本，不能凭商品编码直接复制。 */
    public record Apply(@NotBlank String version, @NotBlank String source, @NotBlank String sourceVersion,
            @NotEmpty @Size(max = 500) List<@Valid @NotNull Selection> lines, Boolean confirmed) { }

    private record Match(String code, String name, String version, int score) { }

    /** 同一数据库快照读取商品状态、版本及候选明细，最多列出三份可核对的配方。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(String code) {
        var target = mapper.missingRecipe(code);
        if (target == null) throw conflict();
        var key = CatalogNames.normalize(target.get("name"));
        var targetPairs = CatalogNames.pairs(key);
        var candidates = mapper.recipeSources().stream()
                .map(row -> new Match(row.get("code"), row.get("name"), row.get("version"),
                        CatalogNames.similarity(key, targetPairs, CatalogNames.normalize(row.get("name")))))
                .filter(match -> match.score() >= 40)
                .sorted(Comparator.comparingInt(Match::score).reversed().thenComparing(Match::code))
                .limit(3)
                .map(match -> new Candidate(match.code(), match.name(), match.version(), match.score(), mapper.lines(match.code())))
                .toList();
        String version = target.get("version");
        return new Preview(target.get("name"), version, TrialFingerprint.of(json, List.of(code, version, candidates)), candidates);
    }

    /** 只把同一预览的名称和数量摘要交给模型，拒绝对变更后的资料沿用旧预览。 */
    public Facts facts(Preview preview, String fingerprint) {
        if (!preview.fingerprint().equals(fingerprint)) throw conflict();
        var details = new ArrayList<String>();
        for (var candidate : preview.candidates()) {
            details.add("参考商品 " + AnalysisFacts.label(candidate.name()) + "，名称相似度 " + candidate.similarity()
                    + "%，共 " + candidate.lines().size() + " 项，最多展示前 12 项");
            candidate.lines().stream().limit(12).forEach(line -> details.add(AnalysisFacts.label(line.get("materialName"))
                    + " × " + line.get("quantity") + " " + AnalysisFacts.label(line.get("unit"))));
        }
        return new Facts("缺配方商品：" + AnalysisFacts.label(preview.name()), "当前共享商品库",
                List.of(new Metric("参考商品", preview.candidates().size())), details);
    }

    /** 与手工编辑共用商品锁和整份保存事务。参考商品、物料或目标变化时均拒绝覆盖。 */
    @Transactional
    public void apply(long actor, String code, Apply request) {
        if (!Boolean.TRUE.equals(request.confirmed()) || code.equals(request.source())) throw invalid();
        recipes.lockProducts(List.of(code, request.source()));
        mapper.lockRecipeMaterials(request.source());
        // 重新匹配，不能接受客户端指定的任意来源或已被标记为下架的旧候选。
        var current = preview(code);
        if (!request.version().equals(current.version())) throw conflict();
        var source = current.candidates().stream()
                .filter(item -> item.code().equals(request.source()) && item.version().equals(request.sourceVersion()))
                .findFirst().orElseThrow(RecipeSuggestionService::conflict);
        var available = new HashMap<String, String>();
        for (var row : source.lines()) {
            if (row.get("unit") == null || row.get("unit").isBlank()) throw conflict();
            available.put(row.get("id"), row.get("materialCode"));
        }
        var lines = new ArrayList<CatalogRecipeService.LineInput>();
        for (var selection : request.lines()) {
            var material = available.remove(selection.id());
            if (material == null) throw invalid();
            CatalogAdministrationService.parseDecimal(selection.quantity(), "用量", true);
            lines.add(new CatalogRecipeService.LineInput(null, material, selection.quantity()));
        }
        recipes.replace(actor, code, new CatalogRecipeService.Save(request.version(), lines));
    }

    private static ApiException conflict() {
        return new ApiException(HttpStatus.CONFLICT, "CATALOG_CONFLICT", "商品、配方或物料已变化，请刷新后重新核对");
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RECIPE", "请检查参考商品和勾选的配方条目，并人工确认");
    }
}
