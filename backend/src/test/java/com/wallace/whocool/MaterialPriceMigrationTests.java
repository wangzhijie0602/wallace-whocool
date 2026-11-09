package com.wallace.whocool;

import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
class MaterialPriceMigrationTests {
    @Test
    void preservesStandardUnitPricesAndDiscardsUnverifiedPricesWhenDroppingPriceColumns() throws Exception {
        String schema = "material_price_it_" + UUID.randomUUID().toString().replace("-", "");
        String base = System.getenv("TEST_DATABASE_URL");
        if (base.contains("currentSchema")) {
            throw new IllegalArgumentException("Unexpected test database scope");
        }
        String url = base + (base.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        String user = System.getenv("TEST_DATABASE_USERNAME");
        String password = System.getenv("TEST_DATABASE_PASSWORD");
        Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema)
                .target("39").load().migrate();

        try (var connection = DriverManager.getConnection(url, user, password)) {
            if (!schema.equals(connection.getSchema())) {
                throw new IllegalStateException("Unexpected test schema");
            }
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            try {
                jdbc.update("""
                    INSERT INTO catalog_materials (code, name, standard_unit, unit_price, unit_price_unit,
                        unit_price_date, unit_price_observed_at, unit_price_source)
                    SELECT code, code, standard_unit, 20, price_unit,
                        DATE '2026-01-01', TIMESTAMPTZ '2026-01-01 12:00:00+00', 'test'
                    FROM (VALUES ('PRICE-VALID', '千克', '千克'), ('PRICE-MISMATCH', '克', '千克'),
                        ('PRICE-UNKNOWN', '千克', NULL), ('PRICE-NO-STANDARD', NULL, NULL))
                        AS fixture(code, standard_unit, price_unit)
                    """);
                String priceFields = """
                    SELECT unit_price, unit_price_date, unit_price_observed_at
                    FROM catalog_materials WHERE code = ?
                    """;
                var validPrice = jdbc.queryForMap(priceFields, "PRICE-VALID");

                Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema)
                        .load().migrate();

                assertThat(jdbc.queryForMap(priceFields, "PRICE-VALID")).isEqualTo(validPrice);
                for (String code : List.of("PRICE-MISMATCH", "PRICE-UNKNOWN", "PRICE-NO-STANDARD")) {
                    assertThat(jdbc.queryForMap(priceFields, code).values()).containsOnlyNulls();
                }
                assertThat(jdbc.queryForMap("SELECT * FROM catalog_materials WHERE code = ?", "PRICE-VALID"))
                        .doesNotContainKeys("unit_price_unit", "unit_price_source");
                jdbc.update("UPDATE catalog_materials SET standard_unit = '克' WHERE code = 'PRICE-VALID'");
                assertThat(jdbc.queryForMap(priceFields, "PRICE-VALID").values()).containsOnlyNulls();
            } finally {
                jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}
