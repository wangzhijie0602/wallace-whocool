package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.StoreKnowledgeMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.StoreKnowledge.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class StoreKnowledgeService {
    private static final int MAX_DOCUMENTS = 100;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final StoreKnowledgeMapper documents;
    private final ManyibaoAccountMapper accounts;
    private final AccountAuthorization authorization;
    private final AnalysisService analysis;
    private final JsonMapper json;

    public StoreKnowledgeService(StoreKnowledgeMapper documents, ManyibaoAccountMapper accounts,
            AccountAuthorization authorization, AnalysisService analysis, JsonMapper json) {
        this.documents = documents;
        this.accounts = accounts;
        this.authorization = authorization;
        this.analysis = analysis;
        this.json = json;
    }

    private void requireAccess(long owner, long account) {
        authorization.requireAuthority(owner, "ai:use");
        if (accounts.findView(owner, account) == null) throw DemandService.missing();
    }

    /** 管理列表允许查看本店已过期文档，检索使用独立的有效期查询。 */
    public List<Document> list(long owner, long account) {
        requireAccess(owner, account);
        return documents.list(owner, account);
    }

    /** 锁定门店后检查容量，避免并发新增突破单店检索上限。 */
    @Transactional
    public void create(long owner, long account, Edit edit) {
        authorization.requireAuthority(owner, "ai:use");
        if (accounts.lock(owner, account) == null) throw DemandService.missing();
        if (documents.count(owner, account) >= MAX_DOCUMENTS) throw invalid("每店最多保存 100 份文档，请清理旧文档");
        documents.create(owner, account, UUID.randomUUID(), checked(edit));
    }

    /** 编辑替换当前稿。版本冲突或文档不属于当前门店时不覆盖。 */
    public void update(long owner, long account, UUID id, Edit edit) {
        requireAccess(owner, account);
        if (edit.version() == null || documents.update(owner, account, id, checked(edit)) != 1) throw changed();
    }

    /** 只删除当前版本，不能用旧页面删除已修订文档。 */
    public void delete(long owner, long account, UUID id, long version) {
        requireAccess(owner, account);
        if (documents.delete(owner, account, id, version) != 1) throw changed();
    }

    /** 首次查询仅返回本地片段。确认后重新检索，模型返回后再次复核授权、时效和版本。 */
    public Result query(long owner, long account, Query query) {
        String question = text(query.question(), 200);
        if (KnowledgeSearch.normalize(question).length() < 2) throw invalid("请至少输入两个有效字符");
        var hits = retrieve(owner, account, question);
        String fingerprint = TrialFingerprint.of(json, List.of(owner, account, question, hits));
        if (query.fingerprint() != null && !fingerprint.equals(query.fingerprint())) throw changed();
        if (hits.isEmpty()) return new Result(hits, null, null, "没有找到有效依据，请更换关键词或补充文档。");
        if (query.fingerprint() == null) return new Result(hits, fingerprint, null, "");
        var facts = new Facts(AnalysisFacts.maskCredentials(question), "", List.of(),
                hits.stream().map(c -> AnalysisFacts.maskCredentials(c.excerpt())).toList());
        var report = analysis.generate(new Scope(owner, account, "knowledge"), facts, "", List.of());
        if (!hits.equals(retrieve(owner, account, question))) throw changed();
        // 永远不返回模型的自由文本。仅接受当前候选列表内的一个编号。
        String choice = report.analysis();
        if (choice.matches("[1-9]") && Integer.parseInt(choice) <= hits.size()) {
            return new Result(hits, fingerprint, Integer.valueOf(choice), "");
        }
        String notice = report.notice() == null || report.notice().isBlank()
                ? "没有足够依据直接回答，请核对下方候选原文。" : report.notice();
        return new Result(hits, fingerprint, null, notice);
    }

    private List<Citation> retrieve(long owner, long account, String question) {
        requireAccess(owner, account);
        return KnowledgeSearch.search(documents.active(owner, account, LocalDate.now(SHANGHAI)), question);
    }

    private static Edit checked(Edit edit) {
        if (edit.expiresOn() != null && (edit.expiresOn().getYear() < 1 || edit.expiresOn().getYear() > 9999)) {
            throw invalid("请检查有效期");
        }
        return new Edit(text(edit.title(), 100), text(edit.source(), 200), text(edit.content(), 12000),
                edit.expiresOn(), edit.version());
    }

    private static String text(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit || value.indexOf(0) >= 0) {
            throw invalid("请填写有效内容，最多 " + limit + " 个字符");
        }
        return value.strip();
    }

    private static ApiException changed() {
        return new ApiException(HttpStatus.CONFLICT, "KNOWLEDGE_CHANGED", "文档已变化或不可用，请刷新文档或重新检索");
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_KNOWLEDGE", message);
    }
}
