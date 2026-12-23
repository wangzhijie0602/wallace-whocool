package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.MysqlDevCheck.require;

import com.wallace.whocool.config.UuidTypeHandler;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.mapper.AiUsageMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.AiUsageService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 独立连接竞争同一用户额度，禁用账号和模拟计量只保留到本次验证结束。 */
public final class AiQuotaCheck {
    private AiQuotaCheck() { }

    interface Samples {
        @Select("SELECT COALESCE(SUM(calls),0) FROM ai_daily_calls WHERE owner_id=#{owner}")
        int total(long owner);

        @Select("""
                SELECT COUNT(*) FROM ai_call_usage WHERE owner_id=#{owner}
                  AND usage_day=DATE(started_at + INTERVAL 8 HOUR - INTERVAL 390 MINUTE)
                """)
        int registered(long owner);

        @Delete("DELETE FROM ai_call_usage WHERE owner_id=#{owner}")
        void removeDetails(long owner);

        @Delete("DELETE FROM ai_daily_calls WHERE owner_id=#{owner}")
        void removeDays(long owner);
    }

    /** 仅连接已校验的 MySQL 开发库，不启动应用或调用模型。 */
    public static void main(String[] args) throws Exception {
        var pool = new HikariConfig();
        pool.setDataSource(MysqlDevMigration.checkedSource());
        pool.setMaximumPoolSize(4);
        try (var source = new HikariDataSource(pool)) {
            var config = new Configuration(new Environment("dev", new SpringManagedTransactionFactory(), source));
            config.setDatabaseId("mysql");
            config.setMapUnderscoreToCamelCase(true);
            config.getTypeHandlerRegistry().register(new UuidTypeHandler());
            config.addMapper(UserMapper.class);
            config.addMapper(AiUsageMapper.class);
            config.addMapper(Samples.class);
            var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
            var users = session.getMapper(UserMapper.class);
            var samples = session.getMapper(Samples.class);
            var manager = new JdbcTransactionManager(source);
            var tx = new TransactionTemplate(manager);
            String key = "ai-" + UUID.randomUUID();
            System.out.println("并发计量样本账号 " + key);
            long owner = tx.execute(status -> {
                long id = users.create(key, "disabled-test-hash", null).id();
                users.setEnabled(id, false);
                require(!users.findById(id).enabled() && samples.total(id) == 0, "禁用且无历史计量");
                return id;
            });
            try {
                compete(new AiUsageService(session.getMapper(AiUsageMapper.class), manager), owner, samples);
            } finally {
                tx.executeWithoutResult(status -> {
                    require(users.findByUsername(key).id() == owner, "清理前核对临时账号");
                    samples.removeDetails(owner);
                    samples.removeDays(owner);
                    users.delete(owner);
                });
                require(users.findByUsername(key) == null && samples.total(owner) == 0, "清理临时计量");
            }
        }
        System.out.println("开发库并发计量通过，禁用账号和计量样本已清理");
    }

    private static void compete(AiUsageService usage, long owner, Samples samples) throws Exception {
        var start = new CyclicBarrier(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<Future<Integer>>();
            for (int i = 1; i <= 4; i++) {
                var scope = new Scope(owner, i, "sales");
                jobs.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return usage.reserve(UUID.randomUUID(), scope, "fixture", 2, 390);
                }));
            }
            int admitted = 0;
            for (var job : jobs) admitted += job.get(30, TimeUnit.SECONDS);
            require(admitted == 2 && samples.total(owner) == 2 && samples.registered(owner) == 2, "跨店共享额度");
        }
        UUID id = UUID.randomUUID();
        var scope = new Scope(owner, 0, "comparison");
        require(usage.reserve(id, scope, "fixture", 4, 390) == 1, "额度调整");
        try {
            usage.reserve(id, scope, "fixture", 4, 390);
            throw new IllegalStateException("重复计量编号未拒绝");
        } catch (DuplicateKeyException expected) {
            require(samples.total(owner) == 3 && samples.registered(owner) == 3, "登记失败回滚扣次");
        }
        require(usage.finish(id, 0, null, 10, "CANCELLED") == 1
                && usage.finish(id, 1, 2, 11, "SUCCEEDED") == 0 && samples.total(owner) == 3, "取消不退还额度");
    }
}
