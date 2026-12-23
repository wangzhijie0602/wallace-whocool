package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.BackgroundTaskMapper;
import com.wallace.whocool.mapper.BackgroundTaskMapper.Expired;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.BackgroundTaskService.Accepted;
import com.wallace.whocool.service.BackgroundTaskService.Job;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 只在短事务内操作队列。远程请求、生成业务记录和推送通知均在领取事务提交后执行。 */
@Service
public class BackgroundTaskQueue {
    private static final int MAX_ACTIVE_TASKS_PER_ACCOUNT = 8;
    private static final int EXPIRY_BATCH = 128;
    private static final int MAX_ATTEMPTS = 3;
    private final BackgroundTaskMapper mapper;
    private final ManyibaoAccountMapper accounts;
    private final AccessMapper access;
    private final TransactionTemplate transactions;

    public BackgroundTaskQueue(BackgroundTaskMapper mapper, ManyibaoAccountMapper accounts,
            AccessMapper access, PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.accounts = accounts;
        this.access = access;
        transactions = new TransactionTemplate(manager);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 同账号先去重再检查容量。只在新任务或重排提交成功后发出唤醒信号。 */
    public Accepted submit(long owner, long account, Kind kind, String payload, boolean refresh,
            int maxActive, Runnable wake) {
        return transaction(() -> enqueue(owner, account, kind, payload, refresh, maxActive, wake));
    }

    private Accepted enqueue(long owner, long account, Kind kind, String payload, boolean refresh,
            int maxActive, Runnable wake) {
        if (accounts.lock(owner, account) == null) throw BackgroundTaskService.missing();
        UUID reuse = null;
        if (kind == Kind.AI_DAILY) {
            if (!DailyReportService.allowed(access.findUserPermissions(owner))) throw BackgroundTaskService.forbidden();
            var existing = mapper.dailyTask(owner, account, payload);
            if (existing != null) {
                if (!"FAILED".equals(existing.status()) && !(refresh && "SUCCEEDED".equals(existing.status()))) {
                    return new Accepted(existing.id());
                }
                reuse = existing.id();
            }
        } else {
            var existing = mapper.activeId(owner, account, kind.name(), payload);
            if (existing != null) return new Accepted(existing);
        }

        Integer active = mapper.activeCount(account);
        if (active != null && active >= MAX_ACTIVE_TASKS_PER_ACCOUNT)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_QUEUE_FULL", "该门店还有任务正在处理，请稍后再试");
        // 所有实例在同一数据库中串行执行容量检查和插入。独立语句使 READ COMMITTED 看到前一个提交。
        if (!Integer.valueOf(1).equals(mapper.lockCapacity())) {
            throw new IllegalStateException("后台任务容量锁缺失");
        }
        Integer total = mapper.totalActive();
        if (total != null && total >= maxActive) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_CAPACITY_FULL", "系统后台任务已满，请稍后再试");
        }
        UUID id = reuse == null ? UUID.randomUUID() : reuse;
        if (reuse == null) mapper.submit(id, owner, account, kind.name(), payload);
        else if (mapper.requeueDaily(id) != 1) throw BackgroundTaskService.missing();
        // 提交后才能从其他连接看见新任务。回滚时无需唤醒，定时扫描负责进程重启后的恢复。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                wake.run();
            }
        });
        return new Accepted(id);
    }

    /** 跨实例只锁每个账号的最早任务，返回时领取事务已结束。没有候选返回空。 */
    public Job claim() {
        try {
            return transaction(() -> {
                var candidate = mapper.lockNext();
                if (candidate == null) return null;
                UUID token = UUID.randomUUID();
                if (mapper.start(candidate.id(), token) != 1) throw new IllegalStateException("任务领取失败");
                var job = mapper.find(candidate.id(), candidate.owner());
                if (job == null || !token.equals(job.token())) throw new IllegalStateException("任务凭证不一致");
                return job;
            });
        } catch (DuplicateKeyException concurrentClaim) {
            // 唯一索引阻止同账号并行运行，定时调度会再次扫描。
            return null;
        }
    }

    /** 续租限于本实例仍在执行的令牌，过期后不得复活。 */
    public int renew(UUID[] tokens) {
        return tokens.length == 0 ? 0 : transaction(() -> mapper.renew(tokens));
    }

    /** 每次仅处理一批已锁定的过期任务。仅幂等盘点列表和同步可重试一次。 */
    public List<Expired> reap() {
        return transaction(() -> {
            var expired = mapper.lockExpired(EXPIRY_BATCH);
            finish(expired, true);
            finish(expired, false);
            return expired;
        });
    }

    private void finish(List<Expired> expired, boolean retry) {
        var ids = expired.stream().filter(row -> row.retryable() == retry).map(Expired::id).toList();
        if (!ids.isEmpty() && mapper.finishExpired(ids, retry) != ids.size()) {
            throw new IllegalStateException("任务租约巡检更新数量不一致");
        }
    }

    /** 清理已结束超过十四天的回执。 */
    public int expire() {
        return transaction(mapper::expire);
    }

    // 只重试已回滚的数据库短事务，绝不重跑任务业务。已有外层事务时必须交由外层回滚。
    private <T> T transaction(Supplier<T> operation) {
        boolean joined = TransactionSynchronizationManager.isActualTransactionActive();
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(status -> operation.get());
            } catch (PessimisticLockingFailureException conflict) {
                if (joined || attempt >= MAX_ATTEMPTS) throw conflict;
            }
        }
    }
}
