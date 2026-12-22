package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.MysqlDevCheck.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SaveInventoryLedgerRequest;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.UserMapper;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.TransactionIsolationLevel;

/** 双连接必须能看到相同的初始版本，因此只在独立任务中短暂提交合成样本。 */
public final class InventoryRaceCheck {
    private InventoryRaceCheck() {
    }

    private record Sample(String key, long owner, long account, String ledger) {
    }

    /** 等两个写事务都结束后再清理，避免删除与保存互相阻塞。 */
    public static void main(String[] args) throws Exception {
        var factory = MysqlDevCheck.factory();
        var sample = prepare(factory);
        try {
            var start = new CyclicBarrier(2);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> save(factory, sample, start, "甲"));
                var second = pool.submit(() -> save(factory, sample, start, "乙"));
                String a = first.get();
                String b = second.get();
                require(a.isEmpty() != b.isEmpty(), "仅一个请求发生冲突");
                try (var session = factory.openSession(false)) {
                    var saved = InventoryCheck.service(session).quantityLedger(
                            sample.owner(), sample.account(), sample.ledger());
                    require(saved.version() == 1 && (a + b).equals(saved.rows().getFirst().remark()),
                            "只保留成功方的备注和一次版本增量");
                }
            }
        } finally {
            cleanup(factory, sample);
        }
        System.out.println("台账并发保存通过，已复查样本清理结果");
    }

    private static Sample prepare(SqlSessionFactory factory) {
        String key = "inv-" + UUID.randomUUID();
        System.out.println("并发样本账号 " + key);
        try (var session = factory.openSession(false)) {
            var users = session.getMapper(UserMapper.class);
            long owner = users.create(key, "disabled-test-hash", null).id();
            users.setEnabled(owner, false);
            long account = session.getMapper(ManyibaoAccountMapper.class).create(owner, key, "test", "").id();
            var data = session.getMapper(InventoryMapper.class);
            var item = InventoryCheck.summary("01", "店一", "单一", "通过");
            data.writeDocument(owner, account, item);
            long doc = data.writtenDocument(owner, account, item).id();
            data.saveRawDetail(owner, account, doc, "001", InventoryCheck.detail(key));
            // 直接建立快照，避免准备样本时同步到共享物料库。
            String ledger = UUID.randomUUID().toString();
            require(data.createLedger(ledger, owner, account, doc) == 1, "创建并发样本");
            session.commit();
            return new Sample(key, owner, account, ledger);
        }
    }

    private static String save(SqlSessionFactory factory, Sample sample, CyclicBarrier start, String label)
            throws Exception {
        try (var session = factory.openSession(TransactionIsolationLevel.READ_COMMITTED)) {
            var service = InventoryCheck.service(session);
            var initial = service.quantityLedger(sample.owner(), sample.account(), sample.ledger());
            require(initial.version() == 0, "读取相同初始版本");
            start.await(20, TimeUnit.SECONDS);
            try {
                service.save(sample.owner(), sample.account(), sample.ledger(),
                        new SaveInventoryLedgerRequest(0L, Map.of(), Map.of("0", label)));
                session.commit();
                return label;
            } catch (ApiException error) {
                session.rollback();
                if (error.status().value() != 409 || !"INVENTORY_LEDGER_CONFLICT".equals(error.code())) {
                    throw error;
                }
                return "";
            }
        }
    }

    private static void cleanup(SqlSessionFactory factory, Sample sample) {
        try (var session = factory.openSession(false)) {
            var users = session.getMapper(UserMapper.class);
            require(users.findByUsername(sample.key()).id() == sample.owner(), "核对临时账号归属");
            // 外键级联清理该临时账号的绑定、原单和台账。
            users.delete(sample.owner());
            session.commit();
        }
        try (var session = factory.openSession(false)) {
            require(session.getMapper(UserMapper.class).findByUsername(sample.key()) == null
                    && session.getMapper(InventoryMapper.class).ledger(
                            sample.owner(), sample.account(), sample.ledger()) == null, "清理并发样本");
        }
    }
}
