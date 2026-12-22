package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SaveInventoryLedgerRequest;
import com.wallace.whocool.dto.RenameInventoryLedgerRequest;
import com.wallace.whocool.entity.InventoryDocument;
import com.wallace.whocool.entity.InventoryLedger;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.ManyibaoBusinessCache.Kind;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.PageView;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class InventoryService {
    private static final int MAX_REMARK_LENGTH = 200;
    private final ManyibaoAccountMapper accounts;
    private final InventoryMapper data;
    private final ManyibaoClient client;
    private final ManyibaoBusinessCache sharedCache;
    private final ManyibaoPasswordCipher cipher;
    private final InventoryGateway gateway;
    private final InventoryCalculator calculator;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final InventoryMaterialSyncService materialSync;
    private final MaterialPriceService prices;
    private final ManyibaoResponseParser parser;

    public InventoryService(ManyibaoAccountMapper accounts, InventoryMapper data, ManyibaoPasswordCipher cipher,
            InventoryGateway gateway, InventoryCalculator calculator, TransactionTemplate transactions, JsonMapper json,
            InventoryMaterialSyncService materialSync,MaterialPriceService prices,ManyibaoResponseParser parser,
            ManyibaoClient client,ManyibaoBusinessCache sharedCache) {
        this.client=client;
        this.sharedCache=sharedCache;
        this.accounts = accounts; this.data = data; this.cipher = cipher; this.gateway = gateway;
        this.calculator = calculator; this.transactions = transactions; this.json = json;
        this.materialSync = materialSync;
        this.prices=prices;
        this.parser=parser;
    }

    /** 总数、盘点单与关联台账来自同一数据库快照。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<InventoryModels.Document> documents(long owner, long account, int page, int size) {
        account(owner, account);
        long total = data.countDocuments(owner, account);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, size);
        }
        var documents = data.documents(owner, account, size, (long) (page - 1) * size);
        return new PageView<>(views(owner, account, documents), total, page, size);
    }

    public PageView<InventoryModels.Document> query(long owner, long accountId, int page) {
        return query(owner, accountId, page, () -> {});
    }

    /** 在取得门店锁后、写入前校验后台执行权；同步请求无需租约。 */
    PageView<InventoryModels.Document> query(long owner, long accountId, int page, Runnable checkLease) {
        var account = account(owner, accountId);
        var result = gateway.page(account, cipher.decrypt(owner, account.username(), account.passwordCiphertext()), page);
        return transactions.execute(status -> {
            unchanged(account);
            checkLease.run();
            List<InventoryDocument> saved = new ArrayList<>();
            for (var item : result.items()) {
                var document = storeDocument(owner, accountId, item);
                if(result.rawResponseJson()!=null)data.saveRawList(owner,accountId,document.id(),result.rawResponseJson());
                saved.add(document);
            }
            return new PageView<>(views(owner, accountId, saved), result.total(), result.page(), result.size());
        });
    }

    public List<InventoryModels.Document> synchronize(long owner, long accountId) {
        return synchronize(owner, accountId, () -> {});
    }

    /** 在取得门店锁后、写入前校验后台执行权；同步请求无需租约。 */
    List<InventoryModels.Document> synchronize(long owner, long accountId, Runnable checkLease) {
        var account = account(owner, accountId);
        // 外部网络请求在数据库事务之外执行；全部成功后一次提交，失败不发布部分结果。
        var recent = gateway.recent(account, cipher.decrypt(owner, account.username(), account.passwordCiphertext()));
        return transactions.execute(status -> {
            unchanged(account);
            checkLease.run();
            return recent.stream().map(item -> {
                var saved = storeDocument(owner, accountId, item);
                if(item.rawResponseJson()!=null)data.saveRawList(owner,accountId,saved.id(),item.rawResponseJson());
                return view(saved);
            }).toList();
        });
    }

    // 账号锁覆盖写入和回查。门店变更时拒绝整批，不能把列表原文写入原门店的盘点单。
    private InventoryDocument storeDocument(long owner, long accountId, InventoryModels.Summary item) {
        data.writeDocument(owner, accountId, item);
        var saved = data.writtenDocument(owner, accountId, item);
        if (saved == null) {
            throw mismatch();
        }
        return saved;
    }

    public InventoryModels.Snapshot detail(long owner, long accountId, long documentId) {
        account(owner, accountId);
        var document = document(owner, accountId, documentId);
        if (document.rawDetailJson() == null) throw new ApiException(HttpStatus.CONFLICT, "INVENTORY_DETAIL_REQUIRED", "请先获取该盘点单的明细");
        var snapshot = parser.inventory(document.rawDetailJson(),document.storeId(),document.remoteId());
        matches(document,snapshot);
        materialSync.synchronize(snapshot);
        return snapshot;
    }

    public InventoryModels.Snapshot fetchDetail(long owner, long accountId, long documentId) {
        var account = account(owner, accountId);
        var document = document(owner, accountId, documentId);
        String password = cipher.decrypt(owner, account.username(), account.passwordCiphertext());
        var identity = client.cacheIdentity(account,password,document.storeId());
        var key = new Object[]{document.remoteId(),document.billNo(),document.busiDate().toString(),document.storeName(),document.status()};
        var shared = document.rawDetailJson() == null ? sharedCache.find(Kind.INVENTORY,identity,key) : null;
        String raw = shared == null ? gateway.detail(account,password,document.remoteId()).rawResponseJson() : shared.raw();
        if (shared == null) client.confirmCacheIdentity(account,password,identity);
        var result = parser.inventory(raw,document.storeId(),document.remoteId());
        matches(document, result);
        transactions.executeWithoutResult(status -> {
            unchanged(account);
            matches(document(owner, accountId, documentId), result);
            if (data.saveRawDetail(owner,accountId,documentId,result.info().orgCode(),raw) != 1) throw missing();
            if (shared == null) sharedCache.save(Kind.INVENTORY,identity,raw,key);
            materialSync.synchronize(result);
        });
        return result;
    }

    public InventoryModels.Ledger createLedger(long owner, long accountId, long documentId) {
        return createLedgerWithNotice(owner, accountId, documentId, null).ledger();
    }

    public record CreatedLedger(InventoryModels.Ledger ledger, String noticeId) {}

    /** 创建台账并返回实际提醒 ID。明细任务未成功关联时，台账自身的 ID 就是提醒 ID。 */
    public CreatedLedger createLedgerWithNotice(long owner, long accountId, long documentId, UUID taskId) {
        return transactions.execute(status -> {
            var account = account(owner, accountId);
            unchanged(account);
            detail(owner, accountId, documentId);
            String id = UUID.randomUUID().toString();
            if (data.createLedger(id, owner, accountId, documentId) != 1) {
                throw missing();
            }
            var saved = requireLedger(owner, accountId, id);
            boolean linked = taskId != null && data.linkLedgerTask(owner, accountId, documentId, taskId, saved.id()) == 1;
            return new CreatedLedger(ledgerView(saved), linked ? taskId.toString() : saved.id());
        });
    }

    /** 读取同一快照内的台账页和总数，避免并发生成或删除时计数与列表不一致。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<InventoryModels.LedgerSummary> ledgers(long owner, long accountId, int page, int size) {
        account(owner, accountId);
        long total = data.countLedgers(owner, accountId);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, size);
        }
        var ledgers = data.ledgers(owner, accountId, size, (long) (page - 1) * size);
        return new PageView<>(ledgers, total, page, size);
    }

    public InventoryModels.Ledger ledger(long owner, long accountId, String id) {
        account(owner, accountId);
        var ledger = requireLedger(owner, accountId, id);
        materialSync.synchronize(snapshot(ledger));
        return ledgerView(ledger);
    }

    /** 日报和关联分析只重算所选台账数量，不能触发物料补录、读取参考价或查询历史月份。 */
    public InventoryModels.Ledger quantityLedger(long owner, long accountId, String id) {
        return ledgerView(requireLedger(owner, accountId, id), Map.of());
    }

    /** 本期与前两个月的同店月盘来自同一只读事务，缺月不向前递补。 */
    public record AnalysisSnapshot(InventoryModels.Ledger current, List<InventoryModels.Ledger> previous) { }

    /** 分析不触发物料补录，历史期仅重算数量，不读取参考价。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnalysisSnapshot analysisSnapshot(long owner, long accountId, String id) {
        account(owner, accountId);
        var current = requireLedger(owner, accountId, id);
        var month = current.inventoryDate().withDayOfMonth(1);
        var previous = data.comparisonLedgers(owner, accountId, current.sourceStoreId(), month.minusMonths(2), month)
                .stream().map(ledger -> ledgerView(ledger, Map.of())).toList();
        return new AnalysisSnapshot(ledgerView(current), previous);
    }

    /** 按历史原件校验输入行和备注，并使用同一版本原子保存；省略备注时兼容旧客户端。 */
    public InventoryModels.Ledger save(long owner, long accountId, String id, SaveInventoryLedgerRequest request) {
        return transactions.execute(status -> {
            var account = account(owner, accountId);
            unchanged(account);
            var previous = requireLedger(owner, accountId, id);
            var source = snapshot(previous);
            calculator.validate(request.inputs(), source.rows().size());
            String remarksJson = request.remarks() == null ? null : json.writeValueAsString(
                    validateRemarks(request.remarks(), source.rows()));
            int changed = data.saveLedger(owner, accountId, id, request.version(),
                    json.writeValueAsString(request.inputs()), remarksJson);
            if (changed != 1) {
                throw new ApiException(HttpStatus.CONFLICT, "INVENTORY_LEDGER_CONFLICT", "台账已在其他页面更新，请重新打开后再编辑");
            }
            // 仍持有更新产生的行锁，返回本次提交的版本与备注，不在事务外二次读取。
            return ledgerView(requireLedger(owner, accountId, id));
        });
    }

    private Map<String, String> validateRemarks(Map<String, String> remarks, List<InventoryModels.Material> rows) {
        var validRows = new HashSet<String>();
        for (var row : rows) {
            validRows.add(Integer.toString(row.index()));
        }
        Map<String, String> result = new HashMap<>();
        for (var entry : remarks.entrySet()) {
            String remark = entry.getValue();
            if (!validRows.contains(entry.getKey()) || remark == null
                    || remark.codePointCount(0, remark.length()) > MAX_REMARK_LENGTH
                    || remark.codePoints().anyMatch(value -> value == 0 || value == '\r' || value == '\n'
                            || Character.getType(value) == Character.SURROGATE)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LEDGER_REMARK",
                        "盘点备注只能填写在已有物料行中，须为不超过 " + MAX_REMARK_LENGTH + " 字符的单行文本");
            }
            if (!remark.isEmpty()) {
                result.put(entry.getKey(), remark);
            }
        }
        return result;
    }

    /** 与输入保存共享版本；过期请求返回 409，成功后在同一事务读取新版本。 */
    public InventoryModels.LedgerSummary rename(long owner, long accountId, String id, RenameInventoryLedgerRequest request) {
        return transactions.execute(status -> {
            unchanged(account(owner, accountId));
            requireLedger(owner, accountId, id);
            if (data.renameLedger(owner, accountId, id, request.version(), request.name().strip()) != 1) {
                throw new ApiException(HttpStatus.CONFLICT, "INVENTORY_LEDGER_CONFLICT", "台账已在其他页面更新，请刷新后再重命名");
            }
            return data.ledgerSummary(owner, accountId, id);
        });
    }

    public void deleteLedger(long owner,long accountId,String id,long version) {
        transactions.executeWithoutResult(status->{
            unchanged(account(owner,accountId));
            requireLedger(owner,accountId,id);
            if(data.deleteLedger(owner,accountId,id,version)!=1)
                throw new ApiException(HttpStatus.CONFLICT,"INVENTORY_LEDGER_CONFLICT","台账已在其他页面更新，请刷新列表后再删除");
        });
    }

    private InventoryModels.Ledger ledgerView(InventoryLedger ledger) {
        return ledgerView(ledger, prices.prices());
    }

    private InventoryModels.Ledger ledgerView(InventoryLedger ledger, Map<String, MaterialPriceService.Price> materialPrices) {
        var source = snapshot(ledger);
        Map<String, Map<String, BigDecimal>> inputs = json.readValue(ledger.inputsJson(), new TypeReference<>() { });
        Map<String, String> remarks = json.readValue(ledger.remarksJson(), new TypeReference<>() { });
        var rows = source.rows().stream().map(row -> {
            String index = Integer.toString(row.index());
            return calculator.row(row, inputs.getOrDefault(index, Map.of()),
                    MaterialPriceService.inUnit(materialPrices.get(row.code()), row.unit()), remarks.get(index));
        }).toList();
        return new InventoryModels.Ledger(ledger.id(), ledger.accountId(), ledger.documentId(), ledger.version(), source.info(),
                source.info().busiDate().withDayOfMonth(1).plusMonths(1).toString().substring(0,7), rows, ledger.createdAt(), ledger.updatedAt(),
                ledger.name(), ledger.inventoryDate(), ledger.module());
    }

    private InventoryModels.Snapshot snapshot(InventoryLedger ledger) {
        var source=parser.inventory(ledger.rawSourceJson(),ledger.sourceStoreId(),ledger.sourceRemoteId());
        if(!source.info().busiDate().equals(ledger.inventoryDate()) || !source.info().storeName().equals(ledger.sourceStoreName())) throw mismatch();
        return source;
    }

    private InventoryModels.Document view(InventoryDocument row) {
        return new InventoryModels.Document(row.id(), row.accountId(), row.remoteId(), row.storeId(), row.storeName(), row.orgCode(),
                row.busiDate(), row.billNo(), row.status(), row.rawDetailJson() != null, row.fetchedAt(), List.of());
    }
    private List<InventoryModels.Document> views(long owner, long account, List<InventoryDocument> documents) {
        if (documents.isEmpty()) return List.of();
        Map<Long,List<InventoryModels.LedgerLink>> links = new HashMap<>();
        for (var link : data.ledgerLinks(owner, account, documents.stream().map(InventoryDocument::id).toList()))
            links.computeIfAbsent(link.documentId(), ignored -> new ArrayList<>()).add(new InventoryModels.LedgerLink(link.id(),link.name()));
        return documents.stream().map(row -> new InventoryModels.Document(row.id(),row.accountId(),row.remoteId(),row.storeId(),row.storeName(),row.orgCode(),
                row.busiDate(),row.billNo(),row.status(),row.rawDetailJson()!=null,row.fetchedAt(),links.getOrDefault(row.id(),List.of()))).toList();
    }
    private void matches(InventoryDocument document, InventoryModels.Snapshot snapshot) {
        if (!document.remoteId().equals(snapshot.info().remoteId()) || !document.storeId().equals(snapshot.info().storeId())
                || !document.storeName().equals(snapshot.info().storeName()) || !document.busiDate().equals(snapshot.info().busiDate())
                || !document.billNo().equals(snapshot.info().billNo())) throw mismatch();
    }
    private ManyibaoAccount account(long owner, long id) {
        var account = accounts.find(owner, id);
        if (account == null) throw missing();
        return account;
    }
    private void unchanged(ManyibaoAccount before) {
        var current = accounts.lock(before.ownerId(), before.id());
        if (current == null) throw missing();
        if (!current.username().equals(before.username()) || !current.passwordCiphertext().equals(before.passwordCiphertext()))
            throw new ApiException(HttpStatus.CONFLICT, "MANYIBAO_ACCOUNT_CHANGED", "满意堡账号信息已变更，请重新获取");
    }
    private InventoryDocument document(long owner, long account, long id) {
        var document = data.document(owner, account, id);
        if (document == null) throw missing();
        return document;
    }
    private InventoryLedger requireLedger(long owner, long account, String id) {
        var ledger = data.ledger(owner, account, id);
        if (ledger == null) throw missing();
        return ledger;
    }
    private ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "INVENTORY_NOT_FOUND", "满意堡账号、盘点单或台账不存在"); }
    private ApiException mismatch() { return new ApiException(HttpStatus.BAD_GATEWAY, "INVENTORY_SCOPE_MISMATCH", "盘点单与当前账号的门店或单据不匹配，未保存数据"); }
}
