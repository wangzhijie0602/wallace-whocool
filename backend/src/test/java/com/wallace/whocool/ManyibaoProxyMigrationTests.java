package com.wallace.whocool;

import com.wallace.whocool.entity.ManyibaoProxyBinding;
import com.wallace.whocool.mapper.ManyibaoProxyMapper;
import java.sql.DriverManager;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="TEST_DATABASE_URL",matches="jdbc:postgresql:.*")
class ManyibaoProxyMigrationTests {
    @Test void bindingsArePersistentAtomicAndCascadeWithoutChangingAccounts() throws Exception {
        String schema="proxy_it_"+UUID.randomUUID().toString().replace("-","");
        String base=System.getenv("TEST_DATABASE_URL");
        if(base.contains("currentSchema")) throw new IllegalArgumentException("Unexpected test database scope");
        String url=base+(base.contains("?")?"&":"?")+"currentSchema="+schema;
        String user=System.getenv("TEST_DATABASE_USERNAME"),password=System.getenv("TEST_DATABASE_PASSWORD");
        Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("33").load().migrate();
        try(var connection=DriverManager.getConnection(url,user,password)) {
            if(!schema.equals(connection.getSchema())) throw new IllegalStateException("Unexpected test schema");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            try {
                jdbc.update("INSERT INTO app_users(id,username,display_name,password_hash) VALUES(901,'proxy-test','测试用户','unchanged')");
                jdbc.update("INSERT INTO manyibao_accounts(id,owner_id,username,password_ciphertext) VALUES(801,901,'store-one','unchanged'),(802,901,'store-two','unchanged')");
                var before=jdbc.queryForList("SELECT id,owner_id,username,password_ciphertext,remark,created_at,updated_at FROM manyibao_accounts ORDER BY id");
                Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("34").load().migrate();
                jdbc.update("INSERT INTO manyibao_account_proxies(account_id,proxy_host,proxy_port) VALUES(801,'8.8.8.8',8080)");
                var proxyUpgrade=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("35").load();
                assertThat(proxyUpgrade.migrate().migrationsExecuted).isEqualTo(1);
                var latest=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).load();
                latest.migrate();
                var dataSource=new DriverManagerDataSource(url,user,password);
                var config=new Configuration(new Environment("proxy-test",new JdbcTransactionFactory(),dataSource));
                config.setMapUnderscoreToCamelCase(true);
                config.addMapper(ManyibaoProxyMapper.class);
                var factory=new SqlSessionFactoryBuilder().build(config);
                var first=new ManyibaoProxyBinding("8.8.8.8",8080,"encrypted-credentials","fixture-provider");
                var second=new ManyibaoProxyBinding("1.1.1.1",3128,"encrypted-other","fixture-provider");
                try(var session=factory.openSession(true)) {
                    var mapper=session.getMapper(ManyibaoProxyMapper.class);
                    assertThat(mapper.region(801)).isEqualTo(new ManyibaoProxyMapper.Region("13","130900"));
                    assertThat(mapper.region(802)).isEqualTo(new ManyibaoProxyMapper.Region("13","130900"));
                    assertThat(mapper.region(999)).isNull();
                    var legacy=mapper.find(801);
                    assertThat(legacy).isEqualTo(new ManyibaoProxyBinding("8.8.8.8",8080,"",""));
                    assertThat(mapper.removeFailed(801,legacy)).isEqualTo(1);
                    assertThat(mapper.bindIfAbsent(801,first)).isEqualTo(1);
                    assertThat(mapper.bindIfAbsent(801,second)).isZero();
                    assertThat(mapper.bindIfAbsent(802,second)).isEqualTo(1);
                    assertThat(mapper.find(801)).isEqualTo(first);
                    assertThat(mapper.removeFailed(801,second)).isZero();
                    assertThat(mapper.find(801)).isEqualTo(first);
                }
                try(var session=factory.openSession(true)) {
                    var mapper=session.getMapper(ManyibaoProxyMapper.class);
                    assertThat(mapper.find(801)).isEqualTo(first);
                    assertThat(mapper.find(802)).isEqualTo(second);
                    assertThat(mapper.removeFailed(801,first)).isEqualTo(1);
                    assertThat(mapper.find(801)).isNull();
                    assertThat(mapper.bindIfAbsent(801,second)).isEqualTo(1);
                }
                assertThat(jdbc.queryForList("SELECT id,owner_id,username,password_ciphertext,remark,created_at,updated_at FROM manyibao_accounts ORDER BY id")).isEqualTo(before);
                jdbc.update("DELETE FROM manyibao_accounts WHERE id=801");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM manyibao_account_proxies WHERE account_id=801",Integer.class)).isZero();
                jdbc.update("DELETE FROM app_users WHERE id=901");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM manyibao_account_proxies",Integer.class)).isZero();
                assertThat(latest.migrate().migrationsExecuted).isZero();
            } finally {jdbc.execute("DROP SCHEMA \""+schema+"\" CASCADE");}
        }
    }
}
