package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.MysqlDevCheck.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.config.UuidTypeHandler;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.BackgroundTaskMapper;
import com.wallace.whocool.mapper.BackgroundTaskMetricsMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.BackgroundTaskQueue;
import com.wallace.whocool.service.BackgroundTaskService.Job;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 多连接必须能看到其他事务已提交的样本。只在开发库的空表副本上模拟队列和门店。 */
public final class TaskQueueCheck {
    private final BackgroundTaskMapper tasks;
    private final ManyibaoAccountMapper accounts;
    private final BackgroundTaskMetricsMapper metrics;
    private final Samples samples;
    private final BackgroundTaskQueue first;
    private final BackgroundTaskQueue second;
    private final TransactionTemplate tx;
    private final AtomicInteger wakes = new AtomicInteger();

    interface Samples {
        @Insert("""
                INSERT INTO dev_v12_accounts(id,owner_id,username,password_ciphertext)
                VALUES (1, -1, 'a','test'), (2, -1, 'b','test')
                """)
        void prepare();

        @Delete("DELETE FROM dev_v12_tasks")
        void clear();

        @Update("UPDATE dev_v12_tasks SET lease_until=NOW(6)-INTERVAL 1 SECOND WHERE id=#{id}")
        void timeout(UUID id);

        @Update("UPDATE dev_v12_tasks SET finished_at=NOW(6)-INTERVAL 15 DAY WHERE id=#{id}")
        void age(UUID id);
    }

    // 仅本验证器注册。保留容量锁名称字面量，禁止改写到真实任务或门店表。
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static final class Isolate implements Interceptor {
        @Override
        public Object intercept(Invocation call) throws Throwable {
            var bound = ((StatementHandler) call.getTarget()).getBoundSql();
            String sql = bound.getSql().replace("background_tasks", "dev_v12_tasks")
                    .replace("dev_v12_tasks.capacity", "background_tasks.capacity")
                    .replace("manyibao_accounts", "dev_v12_accounts");
            SystemMetaObject.forObject(bound).setValue("sql", sql);
            require(bound.getSql().equals(sql) && (sql.contains("dev_v12_") || sql.contains("FROM application_locks")),
                    "只允许样本表和容量锁");
            return call.proceed();
        }
    }

    private TaskQueueCheck(DataSource source) throws Exception {
        var config = new Configuration(new Environment("dev", new SpringManagedTransactionFactory(), source));
        config.setDatabaseId("mysql");
        config.setMapUnderscoreToCamelCase(true);
        config.getTypeHandlerRegistry().register(new UuidTypeHandler());
        config.addInterceptor(new Isolate());
        config.addMapper(Samples.class);
        config.addMapper(AccessMapper.class);
        config.addMapper(ManyibaoAccountMapper.class);
        config.addMapper(BackgroundTaskMetricsMapper.class);
        String path = "mapper/BackgroundTaskMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        tasks = session.getMapper(BackgroundTaskMapper.class);
        accounts = session.getMapper(ManyibaoAccountMapper.class);
        metrics = session.getMapper(BackgroundTaskMetricsMapper.class);
        samples = session.getMapper(Samples.class);
        var manager = new JdbcTransactionManager(source);
        var access = session.getMapper(AccessMapper.class);
        first = new BackgroundTaskQueue(tasks, accounts, access, manager);
        second = new BackgroundTaskQueue(tasks, accounts, access, manager);
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 建表冲突时直接退出，只删除本次成功创建的副本。 */
    public static void main(String[] args) throws Exception {
        var pool = new HikariConfig();
        pool.setDataSource(MysqlDevMigration.checkedSource());
        pool.setMaximumPoolSize(4);
        try (var source = new HikariDataSource(pool)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("CREATE TABLE dev_v12_tasks LIKE background_tasks");
            try {
                jdbc.execute("CREATE TABLE dev_v12_accounts LIKE manyibao_accounts");
                try {
                    var check = new TaskQueueCheck(source);
                    check.samples.prepare();
                    check.admission();
                    check.leases();
                    check.receipts();
                    check.deadlock();
                } finally {
                    jdbc.execute("DROP TABLE dev_v12_accounts");
                }
            } finally {
                jdbc.execute("DROP TABLE dev_v12_tasks");
            }
        }
        System.out.println("队列竞争、领取、租约、回执和死锁验证通过，已删除副本");
    }

    private UUID page(BackgroundTaskQueue queue, long account, int page, int limit) {
        try {
            return queue.submit(-1, account, Kind.INVENTORY_PAGE, String.valueOf(page), false,
                    limit, wakes::incrementAndGet).taskId();
        } catch (ApiException error) {
            require(error.status().value() == 429 && error.code().equals(
                    limit == 10 ? "BACKGROUND_QUEUE_FULL" : "BACKGROUND_CAPACITY_FULL"), "满载拒绝");
            return null;
        }
    }

    private static <T> List<T> race(Callable<T> a, Callable<T> b) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return a.call();
            });
            barrier.await(10, TimeUnit.SECONDS);
            return java.util.Arrays.asList(b.call(), left.get(20, TimeUnit.SECONDS));
        }
    }

    private void admission() throws Exception {
        tx.executeWithoutResult(status -> {
            page(first, 1, 1, 10);
            status.setRollbackOnly();
        });
        require(tasks.totalActive() == 0 && wakes.get() == 0, "回滚不唤醒");
        var same = race(() -> page(first, 1, 1, 1), () -> page(second, 1, 1, 1));
        require(same.getFirst().equals(same.getLast()) && wakes.get() == 1, "并发复用");
        var last = race(() -> page(first, 1, 2, 2), () -> page(second, 2, 1, 2));
        require((last.getFirst() == null) != (last.getLast() == null) && tasks.totalActive() == 2, "最后一个名额");
        samples.clear();
        for (int i = 1; i <= 8; i++) require(page(first, 1, i, 10) != null, "门店容量");
        require(page(second, 1, 9, 10) == null && page(second, 1, 8, 10) != null, "满载仍复用");
        samples.clear();
    }

    private void leases() {
        UUID head = page(first, 1, 1, 10);
        UUID next = page(first, 1, 2, 10);
        UUID sales = second.submit(-1, 2, Kind.SALES, "{}", false, 10, wakes::incrementAndGet).taskId();
        try (var pool = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(status -> {
                require(tasks.lockNext().id().equals(head), "锁定队首");
                try {
                    require(pool.submit(second::claim).get(10, TimeUnit.SECONDS).id().equals(sales), "跳过锁定门店");
                } catch (Exception error) {
                    throw new IllegalStateException(error);
                }
            });
        }
        Job old = first.claim();
        require(old.id().equals(head) && second.claim() == null, "同门店顺序");
        var sample = metrics.sample();
        require(sample.running() == 2 && sample.queued() == 1, "队列指标");
        try {
            tasks.start(next, UUID.randomUUID());
            throw new IllegalStateException("未阻止重复运行");
        } catch (DuplicateKeyException expected) {
            require(first.renew(new UUID[]{old.token()}) == 1, "运行互斥及续租");
        }
        samples.timeout(head);
        samples.timeout(sales);
        stale(old);
        require(second.reap().size() == 2 && tasks.find(sales, -1).errorStatus() == 503, "非幂等任务中断");
        Job retry = second.claim();
        require(retry.id().equals(head) && !retry.token().equals(old.token()), "接管更换令牌");
        stale(old);
        samples.timeout(head);
        require(!first.reap().getFirst().retryable() && tasks.find(head, -1).errorStatus() == 503, "只恢复一次");
        Job tail = first.claim();
        require(tail.id().equals(next) && tasks.succeed("{}", "ok", next, tail.token()) == 1, "队尾完成");
        samples.clear();
    }

    private void stale(Job job) {
        require(tasks.lockLease(job.id(), job.token()) == null && first.renew(new UUID[]{job.token()}) == 0
                && tasks.succeed("{}", null, job.id(), job.token()) == 0
                && tasks.fail(503, "STALE", "旧任务", job.id(), job.token()) == 0, "拒绝旧租约");
    }

    private void receipts() {
        UUID sync = first.submit(-1, 1, Kind.INVENTORY_SYNC, "null", false, 1, wakes::incrementAndGet).taskId();
        require(sync.equals(second.submit(-1, 1, Kind.INVENTORY_SYNC, "null", false, 1, wakes::incrementAndGet)
                .taskId()), "空请求去重");
        Job job = second.claim();
        require("null".equals(job.request()) && tasks.succeed(null, "ref", sync, job.token()) == 1
                && sync.toString().equals(tasks.receipt(-1, 1, "INVENTORY_SYNC", "ref", "{}")), "仅保存引用");
        UUID id = UUID.randomUUID();
        String day = "\"2026-12-01\"";
        tasks.submit(id, -1, 1, "AI_DAILY", day);
        try {
            tasks.submit(UUID.randomUUID(), -1, 1, "AI_DAILY", day);
            throw new IllegalStateException("未阻止重复日报");
        } catch (DuplicateKeyException expected) {
            require(tasks.dailyTask(-1, 1, day).id().equals(id), "日报唯一且能定位");
        }
        require(tasks.fail(503, "TEST", "测试", id, first.claim().token()) == 1 && tasks.requeueDaily(id) == 1, "日报重排");
        require(tasks.succeed("{}", "ref", id, first.claim().token()) == 1, "日报完成");
        var kinds = List.of("AI_DAILY");
        require("2026-12-01".equals(tasks.notices(-1, true, 50, kinds).getFirst().businessDay()), "日报消息");
        require(id.toString().equals(tasks.receipt(-1, 1, "AI_DAILY", "ref", "{}"))
                && tasks.markRead(id, -1, kinds) == 1 && tasks.receipt(-1, 1, "AI_DAILY", "ref", null).isEmpty(), "已读回执");
        samples.age(id);
        require(first.expire() == 1, "清理过期消息");
        tasks.submit(id, -1, 1, "DEMAND_LEDGER", "{}");
        tasks.succeed("[]", null, id, first.claim().token());
        require(id.toString().equals(tasks.ledgerReceipt(-1, 1, "{}", "[]")), "要货台账回执");
    }

    private void deadlock() throws Exception {
        var barrier = new CyclicBarrier(2);
        var results = race(() -> lockPair(1, 2, barrier), () -> lockPair(2, 1, barrier));
        require(!results.getFirst().equals(results.getLast()), "死锁仅回滚一方");
    }

    private boolean lockPair(long a, long b, CyclicBarrier barrier) {
        try {
            tx.executeWithoutResult(status -> {
                accounts.lock(-1, a);
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                } catch (Exception error) {
                    throw new IllegalStateException(error);
                }
                accounts.lock(-1, b);
            });
            return true;
        } catch (PessimisticLockingFailureException conflict) {
            return false;
        }
    }
}
