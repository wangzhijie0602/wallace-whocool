package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiConversationMapper;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.AiSettingsMapper;
import com.wallace.whocool.mapper.AiUsageMapper;
import com.wallace.whocool.mapper.BusinessActionMapper;
import com.wallace.whocool.mapper.BusinessActionMapper.Action;
import com.wallace.whocool.mapper.GeneratedKey;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper.Row;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.mapper.StoreKnowledgeMapper;
import com.wallace.whocool.service.AiConversationService;
import com.wallace.whocool.service.AiConversationService.Pending;
import com.wallace.whocool.service.InventorySalesAnalysis;
import com.wallace.whocool.service.SalesRecordService;
import com.wallace.whocool.vo.AiSettings;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.StoreKnowledge.Edit;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 在业务样本删除前对照会话摘要。只模拟模型回答，不向外发送单据。 */
final class AiCheck {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate TODAY = LocalDate.of(2026, 2, 1);

    private AiCheck() { }

    static AiConversationService conversations(SqlSession session) {
        return new AiConversationService(session.getMapper(AiConversationMapper.class),
                session.getMapper(AiUsageMapper.class), session.getMapper(ManyibaoAccountMapper.class),
                null, BusinessChecks.transactions(), JSON, session.getMapper(AccessMapper.class));
    }

    static void correlation(SqlSession session, long owner, long store, String ledger) {
        var sales = session.getMapper(SalesRecordMapper.class);
        var records = new SalesRecordService(sales, session.getMapper(ManyibaoAccountMapper.class), JSON);
        var analysis = new InventorySalesAnalysis(InventoryCheck.service(session), records, sales);
        history(session, conversations(session).correlation(owner, store, analysis.snapshot(owner, store, ledger), null), ledger);
        require(session.getMapper(OperatingAlertMapper.class).ledgers(owner, store, TODAY).getFirst().id().equals(ledger),
                "按盘点月筛选台账");
    }

    static void history(SqlSession session, Pending pending, String record) {
        var mapper = session.getMapper(AiConversationMapper.class);
        var scope = pending.scope();
        var id = pending.id();
        var snapshot = mapper.lock(scope, id);
        require(snapshot.recordId().equals(record) && JSON.readValue(snapshot.facts(), Facts.class).equals(pending.facts()),
                "业务统计与会话摘要一致");
        var foreign = new Scope(scope.owner(), -1, scope.module());
        require(mapper.find(foreign, id) == null && mapper.delete(foreign, id) == 0, "会话归属隔离");
        try {
            mapper.begin(id, "重复", new GeneratedKey());
            throw new IllegalStateException("未限制同一会话并发生成");
        } catch (PersistenceException error) {
            if (!(error.getCause() instanceof SQLException sql) || sql.getErrorCode() != 1062
                    || !sql.getMessage().contains("uk_running_message")) throw error;
        }
        require(mapper.finish(id, pending.message(), "CANCELLED", "生成已停止。") == 1
                && mapper.finish(id, pending.message(), "SUCCEEDED", "迟到") == 0, "取消后拒绝迟到回答");
        var key = new GeneratedKey();
        mapper.begin(id, "再次分析", key);
        mapper.touch(id);
        require(mapper.finish(id, key.getId(), "SUCCEEDED", "模拟解读") == 1 && mapper.context(id).size() == 1
                && mapper.messages(id, 10, 0).size() == 2, "取消不进上下文");
        var summary = mapper.page(scope, 10, 0).getFirst();
        require(mapper.count(scope) > 0 && summary.id().equals(id) && summary.topic().equals(pending.facts().topic())
                && summary.period().equals(pending.facts().period()) && "SUCCEEDED".equals(summary.status()), "会话历史");
        if ("scrap".equals(scope.module()) || "demand".equals(scope.module())) {
            require(!session.getMapper(OperatingAlertMapper.class)
                    .periods(scope.owner(), scope.account(), scope.module(), TODAY.plusYears(1)).isEmpty(), "预警历史");
        }
    }

    static void sales(SqlSession session, long owner, long store, long other,
            SalesRecordService.AnalysisSnapshot snapshot, String base) {
        var service = conversations(session);
        var first = service.sales(owner, store, snapshot, null);
        history(session, first, snapshot.id());
        var follow = service.sales(owner, store, snapshot, first.id());
        require(follow.context().size() == 1 && follow.context().getFirst().answer().equals("模拟解读"), "追问上下文");
        var history = session.getMapper(AiConversationMapper.class);
        require(history.delete(first.scope(), first.id()) == 1 && history.messageCount(first.id()) == 0, "删除会话级联");
        var alerts = session.getMapper(OperatingAlertMapper.class);
        var periods = alerts.periods(owner, store, "sales", TODAY);
        require(periods.size() == 2 && periods.getLast().id().equals(base), "预警排除跨年重叠并选最新基期");
        var row = new Row(UUID.randomUUID(), "sales", "total", "ACTIVE", TODAY, TODAY, "HIGH", "{}", 0);
        alerts.insert(owner, store, row);
        require(alerts.find(owner, other, row.id()) == null && alerts.change(owner, store, row, 0) == 1
                && alerts.change(owner, store, row, 0) == 0 && alerts.list(owner, store, "sales").getFirst().version() == 1,
                "预警隔离和版本冲突");
        knowledge(session.getMapper(StoreKnowledgeMapper.class), owner, store, other);
        var account = session.getMapper(ManyibaoAccountMapper.class).find(owner, store);
        var actions = session.getMapper(BusinessActionMapper.class);
        UUID id = UUID.randomUUID();
        actions.insert(owner, new Action(id, store, account.username(), account.updatedAt(), "sales", "RENAME",
                snapshot.id(), snapshot.version(), snapshot.facts().period(), "旧", "新", "PENDING", null, null, null));
        require(actions.lock(owner, other, id) == null && actions.lock(owner, store, id).accountUpdatedAt()
                .isEqual(account.updatedAt()), "操作凭据绑定门店及账号版本");
        require(actions.finish(owner, store, id, "EXECUTED") == 1 && actions.finish(owner, store, id, "CANCELLED") == 0
                && actions.recent(owner, store).getFirst().decidedAt() != null, "审计终态不重复写入");
        var settings = session.getMapper(AiSettingsMapper.class);
        if (settings.find() == null) {
            var limits = new AiSettings(5, 1, 4, 900, 390, 0L);
            require(settings.create(limits) == 1 && settings.create(limits) == 0 && settings.update(limits) == 0
                    && settings.update(settings.find()) == 1 && settings.find().version() == 2, "配置首次保存与乐观锁");
        }
    }

    private static void knowledge(StoreKnowledgeMapper docs, long owner, long store, long other) {
        UUID id = UUID.randomUUID();
        docs.create(owner, store, id, new Edit("开店", "制度", "核对", TODAY, null));
        var edit = new Edit("开店", "制度", "核对新版", null, 1L);
        require(docs.active(owner, store, TODAY).size() == 1 && docs.active(owner, store, TODAY.plusDays(1)).isEmpty()
                && docs.list(owner, other).isEmpty() && docs.update(owner, other, id, edit) == 0, "知识库有效期和隔离");
        require(docs.update(owner, store, id, edit) == 1 && docs.update(owner, store, id, edit) == 0
                && docs.delete(owner, store, id, 2) == 1, "知识库版本");
    }
}
