package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SummarizeScrapRequest;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.vo.DemandModels;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class BackgroundTaskService {
    public static final String RECEIPT_HEADER = "X-Background-Task";
    public static final String LEDGER_RECEIPT_HEADER = "X-Background-Ledger-Task";
    public enum Kind {
        DEMAND_SUMMARY("demand"), DEMAND_LEDGER("demand"), SALES("sales"), MARINADE("marinade"),
        INVENTORY_PAGE("inventory"), INVENTORY_SYNC("inventory"), INVENTORY_DETAIL("inventory"), INVENTORY_LEDGER("inventory"),
        SCRAP_SUMMARY("scrap");

        private final String permission;

        Kind(String module) { this.permission = module + ":access"; }
    }

    public record DateRange(LocalDate startDate, LocalDate endDate) { }
    public record Accepted(UUID taskId) { }
    public record Result(JsonNode value, ApiException failure) { }
    public record Notice(String id, long accountId, Kind kind, String status, OffsetDateTime createdAt,
                         OffsetDateTime finishedAt, boolean unread, String error, Long documentId, String ledgerId,
                         String ledgerName, String storeName) { }
    private record Job(UUID id, UUID token, long owner, long account, Kind kind, String request, String status,
                       String result, String resultRef, int errorStatus, String errorCode, String errorMessage) { }
    private record Output(Object value, String reference) {
        Output(Object value) { this(value, null); }
    }

    private static final int MAX_ACTIVE_TASKS_PER_ACCOUNT = 8;
    private static final int NOTICE_LIMIT = 50;
    private static final Logger log = LoggerFactory.getLogger(BackgroundTaskService.class);
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AccessService users;
    private final AccessMapper access;
    private final ManyibaoAccountMapper accounts;
    private final DemandSummaryService demand;
    private final DemandRecordService demandRecords;
    private final ScrapRecordService scrapRecords;
    private final SalesRecordService salesRecords;
    private final SalesService sales;
    private final MarinadeService marinade;
    private final InventoryService inventory;
    private final ScrapService scrap;
    private final BackgroundTaskEvents events;
    private final ThreadPoolExecutor worker;
    private final int maxActive;
    private final BackgroundTaskMetrics metrics;
    private final Set<UUID> runningTokens = ConcurrentHashMap.newKeySet();

    public BackgroundTaskService(JdbcTemplate jdbc, JsonMapper json, AccessService users, AccessMapper access,
            ManyibaoAccountMapper accounts, DemandSummaryService demand, SalesService sales,
            MarinadeService marinade, InventoryService inventory, ScrapService scrap, BackgroundTaskEvents events,
            DemandRecordService demandRecords, ScrapRecordService scrapRecords, SalesRecordService salesRecords,
            BackgroundTaskMetrics metrics, @Value("${app.background-tasks.workers:4}") int workers,
            @Value("${app.background-tasks.max-active:128}") int maxActive) {
        if (maxActive < 1) throw new IllegalArgumentException("后台活动任务上限必须为正整数");
        this.maxActive = maxActive;
        this.metrics = metrics;
        // 队列只存一个唤醒信号。饱和时合并重复信号，业务任务始终留在数据库，空闲线程会继续领取。
        worker = new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofPlatform().name("manyibao-background-", 1).factory(),
            new ThreadPoolExecutor.DiscardPolicy());
        metrics.bind(worker, maxActive);
        this.jdbc = jdbc;
        this.json = json;
        this.users = users;
        this.access = access;
        this.accounts = accounts;
        this.demand = demand;
        this.demandRecords = demandRecords;
        this.scrapRecords = scrapRecords;
        this.salesRecords = salesRecords;
        this.sales = sales;
        this.marinade = marinade;
        this.inventory = inventory;
        this.scrap = scrap;
        this.events = events;
    }

    /**
     * 先按门店去重，再限制活动任务数。已受理请求即使在满载时也返回原回执。
     * @throws ApiException 门店不存在或容量已满，满载时返回 429 且不创建新任务
     */
    @Transactional
    public Accepted submit(long owner, long account, Kind kind, Object request) {
        if (accounts.lock(owner, account) == null) throw missing();
        String payload = json.writeValueAsString(request);
        var existing = jdbc.query("""
            SELECT id FROM background_tasks
            WHERE owner_id=? AND account_id=? AND kind=? AND request=CAST(? AS jsonb)
                AND status IN ('QUEUED', 'RUNNING')
            ORDER BY created_at LIMIT 1
            """, (rs, row) -> rs.getObject("id", UUID.class), owner, account, kind.name(), payload);
        if (!existing.isEmpty()) return new Accepted(existing.getFirst());

        Integer active = jdbc.queryForObject("""
            SELECT count(*) FROM background_tasks WHERE account_id=? AND status IN ('QUEUED', 'RUNNING')
            """, Integer.class, account);
        if (active != null && active >= MAX_ACTIVE_TASKS_PER_ACCOUNT)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_QUEUE_FULL", "该门店还有任务正在处理，请稍后再试");
        // 所有实例在同一数据库中串行执行容量检查和插入。独立语句使 READ COMMITTED 看到前一个提交。
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext(current_schema()), hashtext('background_tasks.capacity'))");
        Integer total = jdbc.queryForObject(
            "SELECT count(*) FROM background_tasks WHERE status IN ('QUEUED','RUNNING')", Integer.class);
        if (total != null && total >= maxActive) {
            metrics.reject();
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_CAPACITY_FULL", "系统后台任务已满，请稍后再试");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO background_tasks(id, owner_id, account_id, kind, request)
            VALUES (?, ?, ?, ?, CAST(? AS jsonb))
            """, id, owner, account, kind.name(), payload);
        // 提交后才能从其他连接看见新任务。回滚时无需唤醒，定时扫描负责进程重启后的恢复。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                dispatch();
            }
        });
        return new Accepted(id);
    }

    /** 获取系统消息及任务所属门店的显示名称。未关联明细任务的近期台账直接用台账记录生成提醒。 */
    public List<Notice> notices(long owner) {
        var kinds = visibleKinds(owner);
        if (kinds.isEmpty()) return List.of();
        String placeholders = String.join(", ", Collections.nCopies(kinds.size(), "?"));
        var arguments = new ArrayList<Object>();
        arguments.add(owner);
        arguments.addAll(kinds);
        arguments.add(kinds.contains(Kind.INVENTORY_LEDGER.name()));
        arguments.add(owner);
        arguments.add(NOTICE_LIMIT);
        return jdbc.query("""
            WITH entries AS (
                SELECT id::text AS id, owner_id, account_id, kind, status, created_at, finished_at, read_at, error_message,
                    CASE WHEN kind='INVENTORY_DETAIL' THEN CAST(request AS bigint) END AS document_id,
                    ledger_id, ledger.name AS ledger_name
                FROM background_tasks task
                LEFT JOIN LATERAL (
                    SELECT %s AS name FROM inventory_ledgers
                    WHERE id=task.ledger_id AND owner_id=task.owner_id AND account_id=task.account_id
                ) ledger ON true
                WHERE owner_id=? AND kind <> 'INVENTORY_PAGE' AND kind IN (%s)
                UNION ALL
                SELECT id, owner_id, account_id, 'INVENTORY_LEDGER', 'SUCCEEDED', created_at, created_at, notice_read_at, NULL,
                    document_id, id, %s
                FROM inventory_ledgers saved
                WHERE ? AND owner_id=? AND created_at >= CURRENT_TIMESTAMP - INTERVAL '14 days'
                    AND NOT EXISTS (SELECT 1 FROM background_tasks task WHERE task.ledger_id=saved.id
                        AND task.owner_id=saved.owner_id AND task.account_id=saved.account_id)
            ), notice AS (
                SELECT * FROM entries
                ORDER BY CASE WHEN status IN ('QUEUED', 'RUNNING') OR read_at IS NULL THEN 0 ELSE 1 END,
                    COALESCE(finished_at, created_at) DESC, id DESC LIMIT ?
            )
            SELECT notice.*, coalesce(nullif(store.store_name, ''), nullif(account.remark, ''), account.username) AS store_name
            FROM notice
            JOIN manyibao_accounts account ON account.id=notice.account_id AND account.owner_id=notice.owner_id
            LEFT JOIN LATERAL (
                SELECT store_name FROM inventory_documents
                WHERE account_id=notice.account_id AND owner_id=notice.owner_id
                ORDER BY fetched_at DESC, id DESC LIMIT 1
            ) store ON true
            ORDER BY CASE WHEN notice.status IN ('QUEUED', 'RUNNING') OR notice.read_at IS NULL THEN 0 ELSE 1 END,
                COALESCE(notice.finished_at, notice.created_at) DESC, notice.id DESC
            """.formatted(InventoryMapper.LEDGER_NAME, placeholders, InventoryMapper.LEDGER_NAME), (rs, row) -> new Notice(rs.getString("id"), rs.getLong("account_id"),
                Kind.valueOf(rs.getString("kind")), rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class),
                rs.getTimestamp("finished_at") != null && rs.getTimestamp("read_at") == null,
                rs.getString("error_message"), rs.getObject("document_id", Long.class),
                rs.getString("ledger_id"), rs.getString("ledger_name"), rs.getString("store_name")), arguments.toArray());
    }

    /** 确认当前用户可查看的已完成任务或台账提醒。已读、不可见和未知 ID 均按成功空操作处理。 */
    public void markRead(long owner, UUID id) {
        var kinds = visibleKinds(owner);
        if (kinds.isEmpty()) {
            return;
        }
        String placeholders = String.join(", ", Collections.nCopies(kinds.size(), "?"));
        var arguments = new ArrayList<Object>();
        arguments.add(id);
        arguments.add(owner);
        arguments.addAll(kinds);
        int changed = jdbc.update("""
            UPDATE background_tasks SET read_at=CURRENT_TIMESTAMP
            WHERE id=? AND owner_id=? AND finished_at IS NOT NULL AND read_at IS NULL AND kind IN (%s)
            """.formatted(placeholders), arguments.toArray());
        if (changed == 0 && kinds.contains(Kind.INVENTORY_LEDGER.name())) {
            // 台账提醒使用台账主键，已读时间也随原台账保存。
            changed = jdbc.update("""
                UPDATE inventory_ledgers SET notice_read_at=CURRENT_TIMESTAMP
                WHERE id=? AND owner_id=? AND notice_read_at IS NULL
                """, id.toString(), owner);
        }
        if (changed > 0) {
            events.changed(owner);
        }
    }

    private List<String> visibleKinds(long owner) {
        var permissions = access.findUserPermissions(owner);
        return Arrays.stream(Kind.values())
                .filter(kind -> permissions.contains(kind.permission))
                .map(Kind::name)
                .toList();
    }

    public String recordReceipt(long owner, long account, Kind kind, String reference) {
        return findReceipt(owner, account, kind, reference, null);
    }

    public String inventoryReceipt(long owner, long account, long document, Object snapshot) {
        return findReceipt(owner, account, Kind.INVENTORY_DETAIL, Long.toString(document), json.writeValueAsString(snapshot));
    }

    public String ledgerReceipt(long owner, long account, DemandModels.Snapshot snapshot) {
        var ids = snapshot.summary().sources().stream().map(source -> source.info().id()).toList();
        var latest = jdbc.query("""
            SELECT id, read_at FROM background_tasks
            WHERE owner_id=? AND account_id=? AND kind='DEMAND_LEDGER' AND status='SUCCEEDED'
                AND request=CAST(? AS jsonb) AND result=CAST(? AS jsonb)
            ORDER BY finished_at DESC, id DESC LIMIT 1
            """, (rs, row) -> rs.getTimestamp("read_at") == null ? rs.getString("id") : "",
            owner, account, json.writeValueAsString(ids), json.writeValueAsString(snapshot.ledger()));
        return latest.isEmpty() ? "" : latest.getFirst();
    }

    private String findReceipt(long owner, long account, Kind kind, String reference, String snapshot) {
        var latest = jdbc.query("""
            SELECT id, read_at FROM background_tasks
            WHERE owner_id=? AND account_id=? AND kind=? AND status='SUCCEEDED' AND result_ref=?
                AND (result IS NULL OR CAST(? AS jsonb) IS NULL OR result=CAST(? AS jsonb))
            ORDER BY finished_at DESC, id DESC LIMIT 1
            """, (rs, row) -> rs.getTimestamp("read_at") == null ? rs.getString("id") : "",
            owner, account, kind.name(), reference, snapshot, snapshot);
        return latest.isEmpty() ? "" : latest.getFirst();
    }

    public Result result(long owner, UUID id) {
        var rows = jdbc.query("SELECT * FROM background_tasks WHERE id=? AND owner_id=?", this::job, id, owner);
        if (rows.isEmpty()) throw missing();
        Job task = rows.getFirst();
        checkPermission(task);
        return switch (task.status()) {
            case "SUCCEEDED" -> new Result(task.result() == null ? linkedResult(task) : json.readTree(task.result()), null);
            case "FAILED" -> new Result(null, new ApiException(HttpStatus.valueOf(task.errorStatus()), task.errorCode(), task.errorMessage()));
            default -> new Result(null, null);
        };
    }

    /** 有独立业务记录时，任务结果按原账号和记录 ID 读取，保留轮询响应格式。 */
    private JsonNode linkedResult(Job task) {
        String id = task.resultRef();
        if (id == null) throw missing();
        long owner = task.owner(), account = task.account();
        var record = switch (task.kind()) {
            case DEMAND_SUMMARY -> demandRecords.get(owner, account, Long.parseLong(id));
            case SCRAP_SUMMARY -> scrapRecords.get(owner, account, Long.parseLong(id));
            case INVENTORY_DETAIL -> inventory.detail(owner, account, Long.parseLong(id));
            case SALES -> salesRecords.get(owner, account, id);
            case MARINADE -> marinade.get(owner, account, UUID.fromString(id));
            default -> throw missing();
        };
        return json.valueToTree(record);
    }

    @Scheduled(fixedDelay = 1000)
    void dispatch() {
        worker.execute(this::drainQueue);
    }

    private void drainQueue() {
        try {
            while (!worker.isShutdown()) {
                Job task = claimNext();
                if (task == null) return;
                runningTokens.add(task.token());
                try {
                    // 让另一个空闲线程检查其他账号，重启后积压的任务也能并行启动。
                    dispatch();
                    process(task);
                } finally {
                    runningTokens.remove(task.token());
                }
            }
        } catch (RuntimeException cause) {
            log.error("处理后台任务队列失败", cause);
        }
    }

    /** 只领取每个账号最早的任务，避免跳过其他线程正锁定的队首。跨实例竞争由唯一索引兜底。 */
    private Job claimNext() {
        List<Job> claimed;
        try {
            claimed = jdbc.query("""
                UPDATE background_tasks AS task SET status='RUNNING', execution_token=?, lease_until=CURRENT_TIMESTAMP + INTERVAL '3 minutes'
                WHERE task.id=(
                    SELECT waiting.id FROM background_tasks AS waiting
                    WHERE waiting.status='QUEUED' AND NOT EXISTS (
                        SELECT 1 FROM background_tasks AS running
                        WHERE running.account_id=waiting.account_id AND running.status='RUNNING'
                    )
                    AND NOT EXISTS (
                        SELECT 1 FROM background_tasks AS earlier
                        WHERE earlier.account_id=waiting.account_id AND earlier.status='QUEUED'
                          AND (earlier.created_at, earlier.id) < (waiting.created_at, waiting.id)
                    )
                    ORDER BY waiting.created_at, waiting.id LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING task.*
                """, this::job, UUID.randomUUID());
        } catch (DuplicateKeyException concurrentClaim) {
            return null;
        }
        return claimed.isEmpty() ? null : claimed.getFirst();
    }

    private void process(Job task) {
        events.changed(task.owner());
        try {
            checkPermission(task);
            Output output = execute(task);
            String result = output.reference() == null ? json.writeValueAsString(output.value()) : null;
            jdbc.update("""
                UPDATE background_tasks SET status='SUCCEEDED', finished_at=CURRENT_TIMESTAMP,
                    lease_until=NULL, result=CAST(? AS jsonb), result_ref=?
                WHERE id=? AND status='RUNNING' AND execution_token=?
                """, result, output.reference(), task.id(), task.token());
        } catch (ApiException cause) {
            // 过期后可能尚未到下一次巡检，不能提前写失败而跳过恢复。
            if ("BACKGROUND_LEASE_LOST".equals(cause.code())) return;
            fail(task, cause.status(), cause.code(), cause.getMessage());
        } catch (RuntimeException cause) {
            log.error("后台任务 {} 执行失败（{}）", task.id(), task.kind(), cause);
            fail(task, HttpStatus.INTERNAL_SERVER_ERROR, "BACKGROUND_TASK_FAILED", "后台任务失败，请重新发起");
        }
        events.changed(task.owner());
    }

    @Scheduled(fixedDelay = 15000)
    void maintainLeases() {
        // 只续租本实例正在处理的任务，快照采集后已完成的任务由状态条件排除。
        UUID[] tokens = runningTokens.toArray(UUID[]::new);
        if (tokens.length > 0) {
            jdbc.update("""
                UPDATE background_tasks SET lease_until=CURRENT_TIMESTAMP + INTERVAL '3 minutes'
                WHERE execution_token = ANY (?) AND status='RUNNING' AND lease_until >= CURRENT_TIMESTAMP
                """, statement -> statement.setArray(1, statement.getConnection().createArrayOf("uuid", tokens)));
        }
        // 只恢复按单据键覆盖的盘点列表操作。创建历史记录的任务可能已经提交，不能盲目重放。
        var recovered = jdbc.queryForList("""
            UPDATE background_tasks SET status='QUEUED', lease_until=NULL, execution_token=NULL, recovered=TRUE
            WHERE status='RUNNING' AND lease_until < CURRENT_TIMESTAMP
              AND execution_token IS NOT NULL AND NOT recovered AND kind IN ('INVENTORY_PAGE','INVENTORY_SYNC')
            RETURNING owner_id
            """, Long.class);
        if (!recovered.isEmpty()) {
            metrics.recover(recovered.size());
            dispatch();
        }
        var interrupted = jdbc.queryForList("""
            UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP, error_status=503,
                lease_until=NULL, error_code='BACKGROUND_TASK_INTERRUPTED', error_message='后台任务中断，请重新发起'
            WHERE status='RUNNING' AND lease_until < CURRENT_TIMESTAMP
              AND (execution_token IS NULL OR recovered OR kind NOT IN ('INVENTORY_PAGE','INVENTORY_SYNC'))
            RETURNING owner_id
            """, Long.class);
        metrics.interrupt(interrupted.size());
        java.util.stream.Stream.concat(recovered.stream(), interrupted.stream()).distinct().forEach(events::changed);
    }

    @Scheduled(fixedDelay = 3600000)
    void expireTasks() {
        jdbc.update("DELETE FROM background_tasks WHERE finished_at < CURRENT_TIMESTAMP - INTERVAL '14 days'");
    }

    @PreDestroy
    void stopWorker() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(10, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException interrupted) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private Output execute(Job task) {
        long owner = task.owner(), account = task.account();
        return switch (task.kind()) {
            case DEMAND_SUMMARY -> {
                var saved = demand.snapshotAndSave(owner, account, ids(task));
                yield new Output(saved.snapshot(), saved.recordId().toString());
            }
            case DEMAND_LEDGER -> new Output(demand.ledger(owner, account, ids(task)));
            case SCRAP_SUMMARY -> {
                // 旧任务和导入任务仍使用数组，历史保存请求使用带 billIds 的对象。
                if (json.readTree(task.request()).isArray()) {
                    yield new Output(scrap.summarize(owner, account, ids(task)));
                }
                var request = json.readValue(task.request(), SummarizeScrapRequest.class);
                var saved = scrap.summarize(owner, account, request.billIds(), true);
                yield new Output(saved.summary(), saved.recordId() == null ? null : saved.recordId().toString());
            }
            case SALES -> {
                var dates = json.readValue(task.request(), DateRange.class);
                var report = sales.query(owner, account, dates.startDate(), dates.endDate());
                yield new Output(report, report.record().id());
            }
            case MARINADE -> {
                var dates = json.readValue(task.request(), DateRange.class);
                var report = marinade.query(owner, account, dates.startDate(), dates.endDate());
                yield new Output(report, report.record().id().toString());
            }
            case INVENTORY_PAGE -> new Output(inventory.query(owner, account,
                json.readValue(task.request(), Integer.class), () -> requireLease(task)));
            case INVENTORY_SYNC -> new Output(inventory.synchronize(owner, account, () -> requireLease(task)));
            case INVENTORY_DETAIL -> {
                long document = json.readValue(task.request(), Long.class);
                yield new Output(inventory.fetchDetail(owner, account, document), Long.toString(document));
            }
            case INVENTORY_LEDGER -> throw new IllegalStateException("台账提醒由台账记录生成");
        };
    }

    // 与盘点写入使用同一事务，持有任务行锁直到提交，防止旧请求在恢复后回写。
    private void requireLease(Job task) {
        var valid = jdbc.queryForList("""
            SELECT id FROM background_tasks WHERE id=? AND execution_token=? AND status='RUNNING'
                AND lease_until >= CURRENT_TIMESTAMP FOR UPDATE
            """, UUID.class, task.id(), task.token());
        if (valid.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "BACKGROUND_LEASE_LOST", "后台任务已失去执行权限");
    }

    private List<String> ids(Job task) {
        return List.of(json.readValue(task.request(), String[].class));
    }

    private void checkPermission(Job task) {
        if (!users.requireUser(task.owner()).enabled() || !access.findUserPermissions(task.owner()).contains(task.kind().permission))
            throw new ApiException(HttpStatus.FORBIDDEN, "BACKGROUND_TASK_FORBIDDEN", "当前账号无权访问该后台任务");
    }

    private Job job(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Job(rs.getObject("id", UUID.class), rs.getObject("execution_token", UUID.class),
            rs.getLong("owner_id"), rs.getLong("account_id"),
            Kind.valueOf(rs.getString("kind")), rs.getString("request"), rs.getString("status"), rs.getString("result"), rs.getString("result_ref"),
            rs.getInt("error_status"), rs.getString("error_code"), rs.getString("error_message"));
    }

    private void fail(Job task, HttpStatus status, String code, String message) {
        jdbc.update("""
            UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP,
                lease_until=NULL, error_status=?, error_code=?, error_message=? WHERE id=? AND status='RUNNING' AND execution_token=?
            """, status.value(), code, message, task.id(), task.token());
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "BACKGROUND_TASK_NOT_FOUND", "后台任务或门店不存在");
    }
}
