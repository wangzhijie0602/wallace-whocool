package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AiConversationMapper;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.AiHistory.Detail;
import com.wallace.whocool.vo.AiHistory.Summary;
import com.wallace.whocool.vo.AiHistory.Turn;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.MarinadeModels;
import com.wallace.whocool.vo.PageView;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 会话仅基于服务器已授权的记录生成，不接收客户端提供的历史消息或业务正文。 */
@Service
public class AiConversationService {
    private final AiConversationMapper history;
    private final ManyibaoAccountMapper accounts;
    private final AnalysisService analysis;
    private final TransactionTemplate transactions;
    private final JsonMapper json;

    public AiConversationService(AiConversationMapper history, ManyibaoAccountMapper accounts,
            AnalysisService analysis, TransactionTemplate transactions, JsonMapper json) {
        this.history = history;
        this.accounts = accounts;
        this.analysis = analysis;
        this.transactions = transactions;
        this.json = json;
    }

    private record Pending(UUID id, long message, String question, List<Turn> context) { }

    /** 分析已授权台账。会话标识为空时新建，否则只可续问同一台账。 */
    public AnalysisReport inventory(long owner, InventoryModels.Ledger ledger, UUID conversationId) {
        return generate(new Scope(owner, ledger.accountId(), "inventory"), ledger.id(), ledger.version(),
                AnalysisFacts.inventory(ledger), conversationId, "哪些物料值得优先复核？");
    }

    /** 分析已授权腌制记录。配方变化导致统计不同时必须新建会话。 */
    public AnalysisReport marinade(long owner, long account, MarinadeModels.SavedReport saved, UUID conversationId) {
        return generate(new Scope(owner, account, "marinade"), saved.record().id().toString(), saved.record().version(),
                AnalysisFacts.marinade(saved), conversationId, "哪些品类的消耗波动值得关注？");
    }

    private AnalysisReport generate(Scope scope, String record, long version, Facts facts, UUID conversationId,
            String question) {
        // 两个短事务之间不持有数据库连接或行锁。删除会话后，迟到的响应不能重建历史。
        Pending pending = transactions.execute(tx -> start(scope, record, version, facts, conversationId, question));
        var report = analysis.generate(scope.owner(), facts, pending.question(), pending.context());
        String status = report.retryable() ? "FAILED" : "LOCAL";
        if (!report.analysis().isEmpty()) status = "SUCCEEDED";
        String answer = report.analysis().isEmpty() ? report.notice() : report.analysis();
        int changed = history.finish(pending.id(), pending.message(), status, answer);
        if (changed == 0) throw conflict("会话已删除或生成已中断，请刷新后重试。");
        return new AnalysisReport(facts, report.analysis(), report.notice(), report.retryable(), pending.id());
    }

    private Pending start(Scope scope, String record, long version, Facts facts, UUID conversationId, String question) {
        UUID id = conversationId == null ? UUID.randomUUID() : conversationId;
        List<Turn> context = List.of();
        if (conversationId == null) {
            boolean inventory = "inventory".equals(scope.module());
            history.create(scope, id, inventory ? record : null, inventory ? null : UUID.fromString(record),
                    version, json.writeValueAsString(facts));
        } else {
            var snapshot = history.lock(scope, id);
            if (snapshot == null || !snapshot.recordId().equals(record)) throw missing();
            if (snapshot.version() != version || !facts.equals(json.readValue(snapshot.facts(), Facts.class))) {
                throw conflict("记录或统计已变化，请重新开始分析。");
            }
            context = history.context(id).reversed();
            if (!context.isEmpty()) question = "结合此前解读，进一步列出核对步骤和仍缺少的数据。";
            history.touch(id);
        }
        Long message = history.begin(id, question);
        if (message == null) throw conflict("本会话已有分析正在进行。");
        return new Pending(id, message, question, context);
    }

    /** 按最近活动时间倒序分页，同一快照下读取总数与列表。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<Summary> list(Scope scope, int page, int size) {
        if (accounts.findView(scope.owner(), scope.account()) == null) throw missing();
        return new PageView<>(history.page(scope, size, (long) (page - 1) * size), history.count(scope), page, size);
    }

    /** 返回统计快照与问答分页。跨用户、跨账号、跨模块及过期均视为不存在。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(Scope scope, UUID id, int page, int size) {
        var snapshot = history.find(scope, id);
        if (snapshot == null) throw missing();
        var turns = history.messages(id, size, (long) (page - 1) * size);
        return new Detail(json.readValue(snapshot.facts(), Facts.class),
                new PageView<>(turns, history.messageCount(id), page, size));
    }

    /** 删除会话和所有问答，不修改原始业务记录。 */
    public void delete(Scope scope, UUID id) {
        if (history.delete(scope, id) == 0) throw missing();
    }

    /** 请求超时远小于五分钟，回收崩溃遗留的生成状态，禁止自动重发计费请求。 */
    @Scheduled(fixedDelay = 60000)
    public void recover() {
        history.interruptStale();
    }

    /** 访问时已经过滤过期会话，定时清除物理记录及级联消息。 */
    @Scheduled(fixedDelay = 3600000)
    public void purge() {
        history.purge();
    }

    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "AI_CONVERSATION_NOT_FOUND", "会话或账号不存在。");
    }

    private static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, "AI_CONVERSATION_CONFLICT", message);
    }
}
