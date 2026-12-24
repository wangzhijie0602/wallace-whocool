package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 只补录新编码，不用销售原件覆盖已经维护的商品。 */
class SalesDialectTests {
    @Test
    void mysqlKeepsExistingProductAndDoesNotSuppressInvalidRows() throws IOException {
        assertThat(insertSql()).contains("ON DUPLICATE KEY UPDATE code=catalog_products.code")
                .doesNotContain("IGNORE", "ON CONFLICT", "name=", "status=");
    }

    private static String insertSql() throws IOException {
        var config = new MybatisConfiguration();
        String path = "mapper/SalesRecordMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        var products = List.of(new SalesRecordMapper.Product("001", "商品"));
        return config.getMappedStatement(SalesRecordMapper.class.getName() + ".insertProducts")
                .getBoundSql(Map.of("products", products)).getSql();
    }
}
