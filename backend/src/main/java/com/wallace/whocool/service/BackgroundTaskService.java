package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class BackgroundTaskService {
    public enum Kind {
        DEMAND_SUMMARY("demand"), DEMAND_LEDGER("demand"), SALES("sales"), MARINADE("marinade"),
        INVENTORY_PAGE("inventory"), INVENTORY_SYNC("inventory"), INVENTORY_DETAIL("inventory"),
        SCRAP_SUMMARY("scrap");

        private final String permission;

        Kind(String module) { this.permission = module + ":access"; }
    }

    public record DateRange(LocalDate startDate, LocalDate endDate) { }
    public record Accepted(UUID taskId) { }
    public record Notice(UUID id, long accountId, Kind kind, String status, OffsetDateTime createdAt,
                         OffsetDateTime finishedAt, boolean unread, String error, Long documentId) { }
    private record Job(UUID id, long owner, long account, Kind kind, String request, String status,
                       String result, int errorStatus, String errorCode, String errorMessage) { }

    private static final Logger log = LoggerFactory.getLogger(BackgroundTaskService.class);
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AccessService users;
    private final AccessMapper access;
    private final ManyibaoAccountMapper accounts;
    private final DemandSummaryService demand;
    private final SalesService sales;
    private final MarinadeService marinade;
    private final InventoryService inventory;
    private final ScrapService scrap;
    private final BackgroundTaskEvents events;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("manyibao-background").factory());
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile UUID runningId;

    public BackgroundTaskService(JdbcTemplate jdbc, JsonMapper json, AccessService users, AccessMapper access,
            ManyibaoAccountMapper accounts, DemandSummaryService demand, SalesService sales,
            MarinadeService marinade, InventoryService inventory, ScrapService scrap, BackgroundTaskEvents events) {
        this.jdbc = jdbc;
        this.json = json;
        this.users = users;
        this.access = access;
        this.accounts = accounts;
        this.demand = demand;
        this.sales = sales;
        this.marinade = marinade;
        this.inventory = inventory;
        this.scrap = scrap;
        this.events = events;
    }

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
        if (active != null && active >= 8)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_QUEUE_FULL", "该门店还有任务正在处理，请稍后再试");
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO background_tasks(id, owner_id, account_id, kind, request)
            VALUES (?, ?, ?, ?, CAST(? AS jsonb))
            """, id, owner, account, kind.name(), payload);
        return new Accepted(id);
    }

    public List<Notice> notices(long owner) {
        var permissions = access.findUserPermissions(owner);
        var kinds = Arrays.stream(Kind.values()).filter(kind -> permissions.contains(kind.permission)).map(Kind::name).toList();
        if (kinds.isEmpty()) return List.of();
        String placeholders = String.join(", ", Collections.nCopies(kinds.size(), "?"));
        var arguments = new ArrayList<Object>();
        arguments.add(owner);
        arguments.addAll(kinds);
        return jdbc.query("""
            SELECT id, account_id, kind, status, created_at, finished_at, read_at, error_message,
                CASE WHEN kind='INVENTORY_DETAIL' THEN CAST(request AS bigint) END AS document_id
            FROM background_tasks WHERE owner_id=? AND kind IN (%s)
            ORDER BY CASE WHEN status IN ('QUEUED', 'RUNNING') OR read_at IS NULL THEN 0 ELSE 1 END,
                COALESCE(finished_at, created_at) DESC LIMIT 50
            """.formatted(placeholders), (rs, row) -> new Notice(rs.getObject("id", UUID.class), rs.getLong("account_id"),
                Kind.valueOf(rs.getString("kind")), rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class),
                rs.getTimestamp("finished_at") != null && rs.getTimestamp("read_at") == null,
                rs.getString("error_message"), rs.getObject("document_id", Long.class)), arguments.toArray());
    }

    public void markRead(long owner, UUID id) {
        jdbc.update("""
            UPDATE background_tasks SET read_at=CURRENT_TIMESTAMP
            WHERE id=? AND owner_id=? AND finished_at IS NOT NULL AND read_at IS NULL
            """, id, owner);
    }

    public JsonNode result(long owner, UUID id) {
        var rows = jdbc.query("SELECT * FROM background_tasks WHERE id=? AND owner_id=?", this::job, id, owner);
        if (rows.isEmpty()) throw missing();
        Job task = rows.getFirst();
        checkPermission(task);
        return switch (task.status()) {
            case "SUCCEEDED" -> json.readTree(task.result());
            case "FAILED" -> throw new ApiException(HttpStatus.valueOf(task.errorStatus()), task.errorCode(), task.errorMessage());
            default -> null;
        };
    }

    @Scheduled(fixedDelay = 1000)
    void dispatch() {
        if (!busy.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                processNext();
            } catch (RuntimeException cause) {
                log.error("Could not process the background queue", cause);
            } finally {
                runningId = null;
                busy.set(false);
            }
        });
    }

    private void processNext() {
        List<Job> claimed;
        try {
            claimed = jdbc.query("""
                UPDATE background_tasks AS task SET status='RUNNING', lease_until=CURRENT_TIMESTAMP + INTERVAL '3 minutes'
                WHERE task.id=(
                    SELECT waiting.id FROM background_tasks AS waiting
                    WHERE waiting.status='QUEUED' AND NOT EXISTS (
                        SELECT 1 FROM background_tasks AS running
                        WHERE running.account_id=waiting.account_id AND running.status='RUNNING'
                    )
                    ORDER BY waiting.created_at, waiting.id LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING task.*
                """, this::job);
        } catch (DuplicateKeyException concurrentClaim) {
            return;
        }
        if (claimed.isEmpty()) return;
        Job task = claimed.getFirst();
        runningId = task.id();
        events.changed(task.owner());
        try {
            checkPermission(task);
            String result = json.writeValueAsString(execute(task));
            jdbc.update("""
                UPDATE background_tasks SET status='SUCCEEDED', finished_at=CURRENT_TIMESTAMP,
                    lease_until=NULL, result=CAST(? AS jsonb)
                WHERE id=? AND status='RUNNING'
                """, result, task.id());
        } catch (ApiException cause) {
            fail(task, cause.status(), cause.code(), cause.getMessage());
        } catch (RuntimeException cause) {
            log.error("Background task {} failed ({})", task.id(), task.kind(), cause);
            fail(task, HttpStatus.INTERNAL_SERVER_ERROR, "BACKGROUND_TASK_FAILED", "后台任务失败，请重新发起");
        }
        events.changed(task.owner());
    }

    @Scheduled(fixedDelay = 15000)
    void maintainLeases() {
        UUID id = runningId;
        if (id != null) {
            jdbc.update("""
                UPDATE background_tasks SET lease_until=CURRENT_TIMESTAMP + INTERVAL '3 minutes'
                WHERE id=? AND status='RUNNING'
                """, id);
        }
        var interrupted = jdbc.queryForList("""
            UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP, error_status=503,
                lease_until=NULL, error_code='BACKGROUND_TASK_INTERRUPTED', error_message='后台任务中断，请重新发起'
            WHERE status='RUNNING' AND lease_until < CURRENT_TIMESTAMP RETURNING owner_id
            """, Long.class);
        interrupted.stream().distinct().forEach(events::changed);
    }

    @Scheduled(fixedDelay = 3600000)
    void expireTasks() {
        jdbc.update("DELETE FROM background_tasks WHERE finished_at < CURRENT_TIMESTAMP - INTERVAL '14 days'");
    }

    @PreDestroy
    void stopWorker() {
        worker.shutdownNow();
    }

    private Object execute(Job task) {
        long owner = task.owner(), account = task.account();
        return switch (task.kind()) {
            case DEMAND_SUMMARY -> demand.snapshotAndSave(owner, account, ids(task));
            case DEMAND_LEDGER -> demand.ledger(owner, account, ids(task));
            case SCRAP_SUMMARY -> scrap.summarize(owner, account, ids(task));
            case SALES -> {
                var dates = json.readValue(task.request(), DateRange.class);
                yield sales.query(owner, account, dates.startDate(), dates.endDate());
            }
            case MARINADE -> {
                var dates = json.readValue(task.request(), DateRange.class);
                yield marinade.query(owner, account, dates.startDate(), dates.endDate());
            }
            case INVENTORY_PAGE -> inventory.query(owner, account, json.readValue(task.request(), Integer.class));
            case INVENTORY_SYNC -> inventory.synchronize(owner, account);
            case INVENTORY_DETAIL -> inventory.fetchDetail(owner, account, json.readValue(task.request(), Long.class));
        };
    }

    private List<String> ids(Job task) {
        return List.of(json.readValue(task.request(), String[].class));
    }

    private void checkPermission(Job task) {
        if (!users.requireUser(task.owner()).enabled() || !access.findUserPermissions(task.owner()).contains(task.kind().permission))
            throw new ApiException(HttpStatus.FORBIDDEN, "BACKGROUND_TASK_FORBIDDEN", "当前账号无权访问该后台任务");
    }

    private Job job(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Job(rs.getObject("id", UUID.class), rs.getLong("owner_id"), rs.getLong("account_id"),
            Kind.valueOf(rs.getString("kind")), rs.getString("request"), rs.getString("status"), rs.getString("result"),
            rs.getInt("error_status"), rs.getString("error_code"), rs.getString("error_message"));
    }

    private void fail(Job task, HttpStatus status, String code, String message) {
        jdbc.update("""
            UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP,
                lease_until=NULL, error_status=?, error_code=?, error_message=? WHERE id=? AND status='RUNNING'
            """, status.value(), code, message, task.id());
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "BACKGROUND_TASK_NOT_FOUND", "后台任务或门店不存在");
    }
}
