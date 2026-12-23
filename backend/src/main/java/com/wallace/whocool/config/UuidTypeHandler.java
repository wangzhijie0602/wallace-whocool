package com.wallace.whocool.config;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.springframework.stereotype.Component;

/** MySQL 的 CHAR(36) 按字符串绑定，PostgreSQL 保留原生 UUID。历史执行令牌允许为空。 */
@Component
public class UuidTypeHandler extends BaseTypeHandler<UUID> {
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, UUID value, JdbcType jdbcType)
            throws SQLException {
        if ("MySQL".equals(statement.getConnection().getMetaData().getDatabaseProductName())) {
            statement.setString(index, value.toString());
        } else {
            statement.setObject(index, value);
        }
    }

    @Override
    public UUID getNullableResult(ResultSet rs, String column) throws SQLException {
        return parse(rs.getString(column));
    }

    @Override
    public UUID getNullableResult(ResultSet rs, int index) throws SQLException {
        return parse(rs.getString(index));
    }

    @Override
    public UUID getNullableResult(CallableStatement statement, int index) throws SQLException {
        return statement.getObject(index, UUID.class);
    }

    private static UUID parse(String value) throws SQLException {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException error) {
            throw new SQLException("数据库中的 UUID 格式无效", error);
        }
    }
}
