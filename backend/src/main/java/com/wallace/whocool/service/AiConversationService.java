package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiConversationMapper;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.AiUsageMapper;
import com.wallace.whocool.mapper.GeneratedKey;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.AiHistory.Detail;
import com.wallace.whocool.vo.AiHistory.Summary;
import com.wallace.whocool.vo.AiHistory.Turn;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.MarinadeModels;
import com.wallace.whocool.vo.PageView;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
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
    private final AccessMapper access;
    private final AiConversationMapper history;
    private final AiUsageMapper usage;
    private final ManyibaoAccountMapper accounts;
    private final AnalysisService analysis;
    private final TransactionTemplate transactions;
    private final JsonMapper json;

    public AiConversationService(AiConversationMapper history, AiUsageMapper usage, ManyibaoAccountMapper accounts,
            AnalysisService analysis, TransactionTemplate transactions, JsonMapper json, AccessMapper access) {
        this.access = access;
        this.history = history;
        this.usage = usage;
        this.accounts = accounts;
        this.analysis = analysis;
        this.transactions = transactions;
        this.json = json;
    }

    /** 一轮分析的服务端快照。消息主键只在服务内使用，隔离同一会话的不同请求。 */
    public record Pending(Scope scope, Facts facts, UUID id, long message, String question, List<Turn> context,
            List<String> amountReview) {
        /** 无金额明细的请求。 */
        public Pending(Scope scope, Facts facts, UUID id, long message, String question, List<Turn> context) {
            this(scope, facts, id, message, question, context, List.of());
        }
    }

    /** 关联会话绑定台账，销售或配方导致摘要变化时须重新开始。 */
    public Pending correlation(long owner, long account, InventorySalesAnalysis.Snapshot snapshot, UUID conversationId) {
        var scope = new Scope(owner, account, "correlation");
        return transactions.execute(tx -> start(scope, snapshot.id(), snapshot.version(), snapshot.facts(),
                conversationId, "哪些物料的库存推算耗用与销售理论耗用不一致？请分开列出事实与待核实原因。", List.of()));
    }

    /** 校验并登记已授权台账的本轮请求。会话标识为空时新建。 */
    public Pending inventory(long owner, InventoryService.AnalysisSnapshot snapshot, UUID conversationId) {
        var ledger = snapshot.current();
        var scope = new Scope(owner, ledger.accountId(), "inventory");
        var facts = InventoryComparison.facts(snapshot);
        var amounts = canViewPrices(scope) ? InventoryComparison.amounts(ledger) : List.<String>of();
        return transactions.execute(tx -> start(scope, ledger.id(), ledger.version(), facts,
                conversationId, "哪些物料值得优先复核？", amounts));
    }

    /** 进货追问仅复用数量及规格摘要，价格按本轮权限重新生成。 */
    public Pending demand(long owner, long account, DemandRecordService.AnalysisSnapshot snapshot, UUID conversationId) {
        var scope = new Scope(owner, account, "demand");
        return transactions.execute(tx -> start(scope, Long.toString(snapshot.id()), snapshot.version(), snapshot.facts(),
                conversationId, "哪些物料采购量变化明显，哪些规格需要核对？", snapshot.prices()));
    }

    /** 报废分析仅绑定所选快照，销售或配方变化导致统计改变后需新建会话。 */
    public Pending scrap(long owner, long account, ScrapRecordService.AnalysisSnapshot snapshot, UUID conversationId) {
        var scope = new Scope(owner, account, "scrap");
        return transactions.execute(tx -> start(scope, Long.toString(snapshot.id()), snapshot.version(), snapshot.facts(),
                conversationId, "哪些报废物料和审批状态需要复核，报废率是否异常？", snapshot.amounts()));
    }

    /** 基期或覆盖情况引起摘要变化时，追问必须另开会话。 */
    public Pending sales(long owner, long account, SalesRecordService.AnalysisSnapshot snapshot, UUID conversationId) {
        var scope = new Scope(owner, account, "sales");
        return transactions.execute(tx -> start(scope, snapshot.id(), snapshot.version(), snapshot.facts(),
                conversationId, "哪些商品对净销量变化贡献最大，销售结构有何变化？", List.of()));
    }

    /** 校验并登记已授权的腌制分析，配方导致统计变化时必须新建会话。 */
    public Pending marinade(long owner, long account, MarinadeModels.SavedReport saved, UUID conversationId) {
        var scope = new Scope(owner, account, "marinade");
        var facts = AnalysisFacts.marinade(saved);
        return transactions.execute(tx -> start(scope, saved.record().id().toString(), saved.record().version(),
                facts, conversationId, "哪些品类的消耗波动值得关注？", List.of()));
    }

    /** 保留原 JSON 调用。模型请求始终在登记事务提交后执行。 */
    public AnalysisReport generate(Pending pending) {
        var report = analysis.generate(pending.scope(), pending.facts(), pending.question(), pending.context());
        return finish(pending, report);
    }

    /** 已删除或已结束的消息不能被迟到的模型响应覆盖。 */
    AnalysisReport finish(Pending pending, AnalysisReport report) {
        String status = report.retryable() ? "FAILED" : "LOCAL";
        if (!report.analysis().isEmpty()) status = "SUCCEEDED";
        String answer = report.analysis().isEmpty() ? report.notice() : report.analysis();
        int changed = history.finish(pending.id(), pending.message(), status, answer);
        if (changed == 0) throw conflict("会话已删除或生成已中断，请刷新后重试。");
        // 金额不进模型、工具、流式首帧或历史。生成期间可能撤权，最终输出前再次校验。
        var amounts = !pending.amountReview().isEmpty() && canViewPrices(pending.scope())
                ? pending.amountReview() : List.<String>of();
        return new AnalysisReport(pending.facts(), report.analysis(), report.notice(), report.retryable(), pending.id(), amounts);
    }

    private boolean canViewPrices(Scope scope) {
        var permissions = access.findUserPermissions(scope.owner());
        return permissions.contains("goods:price:view") && permissions.contains("ai:use")
                && permissions.contains(scope.module() + ":access");
    }

    // 取消时不保存半截回答，重复取消或已完成时不再修改状态。
    void cancel(Pending pending) {
        history.finish(pending.id(), pending.message(), "CANCELLED", "生成已停止。");
    }

    private Pending start(Scope scope, String record, long version, Facts facts, UUID conversationId, String question,
            List<String> amounts) {
        UUID id = conversationId == null ? UUID.randomUUID() : conversationId;
        List<Turn> context = List.of();
        if (conversationId == null) {
            boolean ledger = "inventory".equals(scope.module()) || "correlation".equals(scope.module());
            history.create(scope, id, ledger ? record : null,
                    "marinade".equals(scope.module()) ? UUID.fromString(record) : null,
                    "sales".equals(scope.module()) ? record : null,
                    "scrap".equals(scope.module()) ? Long.valueOf(record) : null,
                    "demand".equals(scope.module()) ? Long.valueOf(record) : null,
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
        var key = new GeneratedKey();
        try {
            if (history.begin(id, question, key) != 1 || key.getId() == null) {
                throw new IllegalStateException("会话消息主键回填失败");
            }
        } catch (DuplicateKeyException duplicate) {
            throw conflict("本会话已有分析正在进行。");
        }
        return new Pending(scope, facts, id, key.getId(), question, context, amounts);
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
        var facts = json.readValue(snapshot.facts(), Facts.class);
        // 旧回答可能引用销售耗用，销售权限撤销后不可再读取这类问答。
        if ("scrap".equals(scope.module()) && ScrapAnalysis.usesSales(facts)
                && !access.findUserPermissions(scope.owner()).contains("sales:access")) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SALES_ACCESS_REQUIRED", "该会话包含销售分析，需要销售权限。");
        }
        return new Detail(facts,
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
        usage.recover();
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
