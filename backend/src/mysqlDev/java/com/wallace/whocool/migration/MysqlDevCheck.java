package com.wallace.whocool.migration;

import com.wallace.whocool.config.MapperDatabaseId;
import com.wallace.whocool.config.UuidTypeHandler;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiConversationMapper;
import com.wallace.whocool.mapper.AiSettingsMapper;
import com.wallace.whocool.mapper.AiUsageMapper;
import com.wallace.whocool.mapper.BusinessActionMapper;
import com.wallace.whocool.mapper.StoreKnowledgeMapper;
import com.wallace.whocool.mapper.CatalogAdministrationMapper;
import com.wallace.whocool.mapper.CatalogPendingMapper;
import com.wallace.whocool.mapper.CatalogRecipeMapper;
import com.wallace.whocool.mapper.DailyReportMapper;
import com.wallace.whocool.mapper.DemandLedgerMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.ManyibaoBusinessCacheMapper;
import com.wallace.whocool.mapper.MarinadeMapper;
import com.wallace.whocool.mapper.MaterialMatchMapper;
import com.wallace.whocool.mapper.MaterialPriceMapper;
import com.wallace.whocool.mapper.ScheduleMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.CatalogTables;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** 只通过独立开发库任务运行，不加载 Spring、调度器或应用的默认数据库配置。 */
public final class MysqlDevCheck {
    private MysqlDevCheck() {
    }

    interface Samples {
        // 在数据库按二进制比较，避免 MyBatis 将返回的 byte[] 解释为多行单字节结果。
        @Select("SELECT source_file=#{bytes} FROM work_hours_records WHERE owner_id=#{owner} AND id=#{id}")
        boolean matchesWorkbook(@Param("owner") long owner, @Param("id") String id, @Param("bytes") byte[] bytes);

        @Insert("""
            INSERT INTO demand_documents(owner_id, account_id, remote_id, store_id, store_name, deliver_date)
            VALUES (#{owner}, #{account}, '1', '1', '测试', CURRENT_DATE)
            """)
        void demand(@Param("owner") long owner, @Param("account") long account);

        @Insert("""
            INSERT INTO ai_conversations(id, owner_id, account_id, module, record_version, facts)
            VALUES (#{id}, #{owner}, #{account}, 'inventory', 1, JSON_OBJECT())
            """)
        void missingSource(@Param("id") UUID id, @Param("owner") long owner, @Param("account") long account);

        @Insert("""
            INSERT INTO sales_records(id, owner_id, account_id, start_date, end_date, fetched_at,
                line_count, raw_response_json, name)
            VALUES (#{id}, #{owner}, #{account}, CURRENT_DATE, CURRENT_DATE, CURRENT_TIMESTAMP, 0, '{}', '测试')
            """)
        void sale(@Param("id") String id, @Param("owner") long owner, @Param("account") long account);

        @Insert("""
            INSERT INTO ai_conversations(id, owner_id, account_id, module, sales_id, record_version, facts)
            VALUES (#{id}, #{owner}, #{account}, #{module}, #{sale}, 1, JSON_OBJECT())
            """)
        void conversation(@Param("id") UUID id, @Param("owner") long owner, @Param("account") long account,
                @Param("sale") String sale, @Param("module") String module);

        @Select("SELECT 1 FROM application_locks WHERE lock_name = 'catalog_pending_items.write' FOR UPDATE NOWAIT")
        int tryPendingLock();

        @Select("SELECT #{id}")
        UUID echo(UUID id);

        @Select("SELECT unit_compatible FROM catalog_delivery_conversions WHERE delivery_code = #{code}")
        boolean compatible(String code);
    }

    static TransactionTemplate transactions() {
        // 由外层 SqlSession 统一提交或回滚，内部不单独提交。
        return new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
    }

    static SqlSessionFactory factory() throws Exception {
        var source = MysqlDevMigration.checkedSource();
        var config = new Configuration(new Environment("dev", new JdbcTransactionFactory(), source));
        config.setDatabaseId(new MapperDatabaseId().getDatabaseId(source));
        config.setMapUnderscoreToCamelCase(true);
        config.setCallSettersOnNulls(true);
        config.getTypeHandlerRegistry().register(new UuidTypeHandler());
        for (var type : new Class<?>[]{UserMapper.class, AccessMapper.class, ManyibaoAccountMapper.class,
                AiConversationMapper.class, AiSettingsMapper.class, AiUsageMapper.class, BusinessActionMapper.class,
                StoreKnowledgeMapper.class, InventoryCheck.Samples.class, ManyibaoBusinessCacheMapper.class,
                MaterialPriceMapper.class, MaterialMatchMapper.class, DemandLedgerMapper.class,
                DailyReportMapper.class, MarinadeMapper.class, ScheduleMapper.class, Samples.class}) {
            config.addMapper(type);
        }
        for (String name : new String[]{"OperatingAlertMapper", "WorkHoursMapper", "CatalogAdministrationMapper", "CatalogRecipeMapper",
                "ScrapMapper", "ScrapRecordMapper", "DemandMapper", "DemandRecordMapper",
                "SalesRecordMapper", "InventoryMapper", "InventoryMaterialSyncMapper",
                "CatalogPendingMapper", "DemandDeliveryPendingMapper", "DemandSupplierMapper"}) {
            String path = "mapper/" + name + ".xml";
            try (var stream = Resources.getResourceAsStream(path)) {
                new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
            }
        }
        return new SqlSessionFactoryBuilder().build(config);
    }

    /** 所有样本在同一连接中验证，成功或异常均回滚。自增主键可能留下空号。 */
    public static void main(String[] args) throws Exception {
        var factory = factory();
        var id = UUID.randomUUID();
        try (var session = factory.openSession(false)) {
            try {
                require(id.equals(session.getMapper(Samples.class).echo(id)), "UUID 往返");
                verifyAccounts(session, id.toString());
                InventoryCheck.verify(session, id.toString());
                // Spring Session 复用外层连接，不允许自己的事务模板提前提交测试数据。
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(session.getConnection(), true));
                verifySession(new JdbcIndexedSessionRepository(jdbc, TransactionOperations.withoutTransaction()),
                        session.getMapper(UserMapper.class), id.toString());
                verifyCatalog(session, id.toString());
                SalesCheck.verify(session, id.toString());
                DemandCheck.verify(session, id.toString());
                ScrapCheck.verify(session, id.toString());
                MarinadeCheck.verify(session, id.toString());
                StaffCheck.verify(session, id.toString());
                PendingCatalogCheck.verify(session, id.toString());
                // 第二连接必须立即遇到真实的行锁冲突，不能靠等待超时推断锁是否生效。
                try (var other = factory.openSession(false)) {
                    try {
                        other.getMapper(Samples.class).tryPendingLock();
                        throw new IllegalStateException("其他事务不应取得待完善资料锁");
                    } catch (PersistenceException conflict) {
                        if (!(conflict.getCause() instanceof java.sql.SQLException sql) || sql.getErrorCode() != 3572) {
                            throw conflict;
                        }
                    } finally {
                        other.rollback(true);
                    }
                }
            } finally {
                session.rollback(true);
            }
        }
        try (var check = factory.openSession(false)) {
            require(check.getMapper(Samples.class).tryPendingLock() == 1, "回滚后待完善资料行锁释放");
            require(check.getMapper(UserMapper.class).findByUsername(id.toString()) == null, "用户样本已回滚");
            require(check.getMapper(CatalogRecipeMapper.class).product(id.toString()) == null, "配方样本已回滚");
            require(check.getMapper(CatalogPendingMapper.class)
                    .count("%" + id + "%", "") == 0, "待完善样本已回滚");
            SalesCheck.verifyRollback(check, id.toString());
            require(check.getMapper(UserMapper.class).findByUsername("dem-" + id) == null, "要货账号回滚");
            require(check.getMapper(UserMapper.class).findByUsername("bf-" + id) == null, "报废账号回滚");
            require(check.getMapper(UserMapper.class).findByUsername("yz-" + id) == null, "腌制账号回滚");
            require(check.getMapper(UserMapper.class).findByUsername("hr-" + id) == null, "工时及排班账号回滚");
            check.rollback(true);
        }
        System.out.println("开发库验证通过，样本事务已回滚。");
    }

    private static void verifyAccounts(SqlSession session, String key) {
        var users = session.getMapper(UserMapper.class);
        var access = session.getMapper(AccessMapper.class);
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var samples = session.getMapper(Samples.class);
        access.lockAccessChanges();
        var user = users.create(key, "disabled-test-hash", null);
        long owner = user.id();
        require(user.createdAt() != null && users.count(key, 0, true) == 1, "用户查询");
        var account = accounts.create(owner, key, "test", "");
        samples.demand(owner, account.id());
        require(accounts.update(owner, account.id(), key + "x", "test", "", "13", "130900") == null,
                "已同步账号禁止改名");
        require(accounts.update(owner, account.id(), key, "test", "允许改备注", "13", "130900") != null,
                "同名账号允许更新");
        expectConstraint(() -> samples.missingSource(UUID.randomUUID(), owner, account.id()), "ck_ai_conversation_source");
        samples.sale(key, owner, account.id());
        expectConstraint(() -> samples.conversation(UUID.randomUUID(), owner, account.id(), key, "scrap"),
                "ck_ai_conversation_source");
        samples.conversation(UUID.randomUUID(), owner, account.id(), key, "sales");
        var role = access.createRole(key, key);
        access.allowRoleAssignment(role.id(), access.findRoleByCode("USER").id());
        expectConstraint(() -> access.allowRoleAssignment(role.id(), role.id()), "ck_distinct_delegated_roles");
        if (access.findSuperAdminId() == null) {
            access.assignRole(owner, access.findRoleByCode("SUPER_ADMIN").id());
            require(access.isProtectedAccount(owner), "受保护用户视图");
            users.setEnabled(owner, false);
            users.delete(owner);
            require(users.findById(owner).enabled(), "超级管理员保护");
        } else {
            System.out.println("已有超级管理员，跳过分配与禁用测试。");
        }
    }

    private static <S extends Session> void verifySession(SessionRepository<S> repository, UserMapper users, String key) {
        S value = repository.createSession();
        value.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, key);
        value.setAttribute("sample", key);
        repository.save(value);
        require(key.equals(repository.findById(value.getId()).getAttribute("sample")), "会话属性读取");
        users.deleteSessions(key);
        require(repository.findById(value.getId()) == null, "按账号撤销会话");
    }

    private static void verifyCatalog(SqlSession session, String key) {
        var catalog = session.getMapper(CatalogAdministrationMapper.class);
        var recipes = session.getMapper(CatalogRecipeMapper.class);
        var materials = CatalogTables.require("catalog_materials");
        var products = CatalogTables.require("catalog_products");
        catalog.create(products, Map.of("code", key, "name", key));
        catalog.create(materials, Map.of("code", key, "name", "测试物料".repeat(100), "standard_unit", "克"));
        catalog.create(CatalogTables.require("catalog_delivery_options"), Map.of("delivery_code", key,
                "delivery_name", key, "material_code", key, "delivery_unit", "袋", "conversion_unit", "克",
                "conversion_factor", 1));
        require(session.getMapper(Samples.class).compatible(key), "配送单位换算");
        recipes.addLine(key, key, BigDecimal.TEN);
        recipes.addLine(key, key, BigDecimal.ONE);
        var first = recipes.lines(key).getFirst();
        require("10".equals(first.get("quantity")), "整数用量回填");
        var before = recipes.product(key).get("recipe_version");
        recipes.updateLine(key, new BigDecimal("1.25"), key, first.get("id"));
        require(!before.equals(recipes.product(key).get("recipe_version")), "配方行修改更新版本");
        require("1.25".equals(recipes.lines(key).getFirst().get("quantity")), "小数用量回填");
        String summary = recipes.list(key, 1, 0).getFirst().get("recipe_summary");
        require(summary != null && summary.contains(" × 1.25 克；") && summary.endsWith(" × 1 克"), "长配方及小数");
        session.getMapper(MaterialPriceMapper.class).updatePrice(BigDecimal.ONE, LocalDate.now(),
                OffsetDateTime.now(), key, "克");
        var original = catalog.list(materials, key, "", 1, 0).getFirst();
        require(catalog.update(materials, Map.of("standard_unit", "克"), Map.of("code", key),
                (String) original.get("version")) == 1, "保留原单位");
        var priced = catalog.list(materials, key, "", 1, 0).getFirst();
        require("1".equals(priced.get("unit_price")), "保留原价并去除小数补零");
        Map<String, String> keys = Map.of("code", key);
        Map<String, Object> change = Map.of("standard_unit", "千克");
        String version = (String) priced.get("version");
        require(catalog.update(materials, change, keys, version) == 1, "更新单位");
        require(catalog.update(materials, change, keys, version) == 0, "拒绝旧版本");
        require(catalog.list(materials, key, "", 1, 0).getFirst().get("unit_price") == null, "清空旧单价");
        require(!session.getMapper(Samples.class).compatible(key), "单位不匹配");
    }

    static void expectConstraint(Runnable write, String name) {
        try {
            write.run();
        } catch (PersistenceException error) {
            if (error.getCause() instanceof java.sql.SQLException sql && sql.getErrorCode() == 3819
                    && sql.getMessage().contains(name)) {
                return;
            }
            throw error;
        }
        throw new IllegalStateException("未拒绝非法数据 " + name);
    }

    static void require(boolean ok, String item) {
        if (!ok) {
            throw new IllegalStateException("验证失败 " + item);
        }
    }
}
