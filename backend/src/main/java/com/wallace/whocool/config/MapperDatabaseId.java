package com.wallace.whocool.config;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.DatabaseIdProvider;
import org.springframework.stereotype.Component;

/** 迁移期间仅在真实 MySQL 连接上启用专用 SQL，原 PostgreSQL 继续使用默认语句。 */
@Component
public final class MapperDatabaseId implements DatabaseIdProvider {
    @Override
    public String getDatabaseId(DataSource source) throws SQLException {
        try (var connection = source.getConnection()) {
            return "MySQL".equals(connection.getMetaData().getDatabaseProductName()) ? "mysql" : null;
        }
    }
}
