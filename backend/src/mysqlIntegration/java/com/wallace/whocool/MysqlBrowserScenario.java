package com.wallace.whocool;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.DemandGateway;
import com.wallace.whocool.service.InventoryGateway;
import com.wallace.whocool.service.ManyibaoClient;
import com.wallace.whocool.service.ManyibaoPasswordCipher;
import com.wallace.whocool.service.ManyibaoResponseParser;
import com.wallace.whocool.service.ScrapGateway;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.SalesModels;
import com.wallace.whocool.vo.ScrapModels;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.mockito.stubbing.Answer;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** 仅替换外部门店数据源。浏览器经过 Vite 代理访问真实 Spring 会话、任务线程和隔离表。 */
final class MysqlBrowserScenario {
    private MysqlBrowserScenario() {
    }

    static void run(String device, Path temp, int port, ApplicationContext context, JdbcTemplate jdbc) throws Exception {
        prepareGateways(context);
        long owner = jdbc.queryForObject("SELECT id FROM app_users WHERE username='admin'", Long.class);
        var cipher = context.getBean(ManyibaoPasswordCipher.class);
        context.getBean(ManyibaoAccountMapper.class).create(owner, "browser-store",
                cipher.encrypt(owner, "browser-store", "mock-secret"), "联调门店");
        jdbc.update("INSERT INTO catalog_products(code,name) VALUES ('B01','香辣鸡腿堡')");
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES ('B01','11003',2)");
        var workbook = Files.write(temp.resolve("考勤.xlsx"), WorkHoursFixtures.simple());
        var builder = new ProcessBuilder("node", "node_modules/@playwright/test/cli.js", "test",
                "--config=playwright.mysql.config.ts", "--project=" + device);
        builder.directory(new File("../frontend"));
        var env = builder.environment();
        // 前端子进程只继承运行浏览器必需的环境，避免传出数据库凭据和模型密钥。
        env.keySet().retainAll(Set.of("PATH", "HOME", "TMPDIR", "LANG", "CI", "DISPLAY", "XDG_RUNTIME_DIR",
                "PLAYWRIGHT_BROWSERS_PATH", "PLAYWRIGHT_CHANNEL", "BROWSER_SCREENSHOTS"));
        env.put("BROWSER_DEVICE", device);
        env.put("BROWSER_BACKEND_PORT", Integer.toString(port));
        env.put("BROWSER_WORKBOOK", workbook.toString());
        env.put("VITE_API_BASE_URL", "/api");
        var output = temp.resolve("browser.log");
        var process = builder.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            if (!process.waitFor(6, TimeUnit.MINUTES)) {
                throw new AssertionError("浏览器测试超时");
            }
            if (process.exitValue() != 0) {
                // 只输出聚合状态，不把任务参数、业务结果或会话写入 CI 日志。
                var states = jdbc.queryForList("""
                        SELECT kind, status, COUNT(*) AS total FROM background_tasks GROUP BY kind, status
                        """);
                throw new AssertionError(Files.readString(output) + "\n后台任务状态 " + states);
            }
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroy);
                process.destroy();
            }
        }
    }

    private static void prepareGateways(ApplicationContext context) {
        var day = LocalDate.of(2026, 10, 27);
        var inventory = context.getBean(InventoryGateway.class);
        var doc = new InventoryModels.Summary("900", "101", "联调门店", "ORG", day, "INV900", "");
        when(inventory.recent(any(), anyString())).thenReturn(List.of(doc));
        when(inventory.page(any(), anyString(), anyInt())).thenReturn(new PageView<>(List.of(doc), 1, 1, 10));
        var material = new InventoryModels.Material(0, "11003", "腿肉", "片", BigDecimal.TEN, null, null, null);
        when(inventory.detail(any(), anyString(), anyString())).thenReturn(NativeReplies.inventory(doc, List.of(material)));

        var demand = context.getBean(DemandGateway.class);
        var order = new DemandModels.Delivery("driver:701", "101", "联调门店", "YS701", "YS701", day,
                "", "", "delivery_driver_order");
        when(demand.driverPage(any(), anyString(), anyInt(), any(), any()))
                .thenReturn(new PageView<>(List.of(order), 1, 1, 30));
        var detail = context.getBean(ManyibaoResponseParser.class).driverDetail("""
                {"code":200,"data":{"info":{"id":701,"storeId":"101","storeName":"联调门店","billNo":"YS701",
                "billType":"delivery_driver_order","deliveryDate":"2026-10-27"},
                "list":[{"id":1,"billId":701,"billNo":"YS701","xcCode":"XC701","materialCode":"D01",
                "materialName":"冷冻腿肉","unitName":"箱","deliveNum":"10"}]}}
                """, order);
        when(demand.demandDetails(any(), anyString(), any())).thenReturn(List.of(detail));

        var scrap = context.getBean(ScrapGateway.class);
        var bill = new ScrapModels.Bill("1001", "101", "联调门店", "BF1001", day, "approved", "过期", BigDecimal.ONE);
        when(scrap.page(any(), anyString(), anyInt(), any(), any()))
                .thenReturn(new PageView<>(List.of(bill), 1, 1, 10, "{\"code\":200}"));
        when(scrap.catalog(any(), anyString())).thenReturn(NativeReplies.catalog(
                List.of(new ScrapModels.Material("110", "11003", "腿肉", "片")), "{}"));
        var waste = new ScrapModels.Line("99", "110", "", "", "", BigDecimal.ONE, BigDecimal.TEN, null);
        when(scrap.detail(any(), anyString(), any())).thenReturn(NativeReplies.scrap(bill, List.of(waste), "{}"));

        var client = context.getBean(ManyibaoClient.class);
        var scope = new ManyibaoClient.SalesCacheScope(new ManyibaoClient.CacheIdentity("987", "101"),
                Map.of("ifWholeStore", "true"));
        Answer<SalesModels.Report> sales = call -> new SalesModels.Report(call.getArgument(2), call.getArgument(3),
                OffsetDateTime.now(), List.of(new SalesModels.Row("B01", "香辣鸡腿堡", BigDecimal.TEN)), """
                {"status":0,"data":{"columns":[{"id":"item_num"},{"id":"item_name"},{"id":"item_count"}],
                 "rows":[{"item_num":"B01","item_name":"香辣鸡腿堡","item_count":10}]}}
                """);
        when(client.sales(any(), anyString(), any(), any())).thenAnswer(sales);
        when(client.salesCacheScope(any(), anyString())).thenReturn(scope);
        when(client.salesWithScope(any(), anyString(), any(), any()))
                .thenAnswer(call -> new ManyibaoClient.ScopedSales(sales.answer(call), scope));
    }
}
