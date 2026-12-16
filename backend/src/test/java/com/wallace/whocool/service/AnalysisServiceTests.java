package com.wallace.whocool.service;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.vo.AnalysisReport;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import com.wallace.whocool.vo.AiHistory.Turn;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.MarinadeModels;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisServiceTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private final LocalDate day = LocalDate.of(2026, 12, 1);

    private InventoryModels.Ledger ledger() {
        var item = new InventoryModels.Material(1, "private-code", "鸡腿", "个", BigDecimal.TEN, null, null, null);
        var calculator = new InventoryCalculator();
        var inputs = Map.of("G", BigDecimal.valueOf(5), "E", BigDecimal.ZERO, "C", BigDecimal.ZERO,
                "I", BigDecimal.ONE, "L", BigDecimal.ONE);
        var row = calculator.row(item, inputs, new BigDecimal("7654.32"), "private-remark");
        return new InventoryModels.Ledger("private-id", 11, 2, 0, null, "",
                List.of(row, calculator.row(item, Map.of())), null, null, "private-name", day, "");
    }

    private MarinadeModels.SavedReport marinade() {
        var record = new MarinadeModels.Record(null, day, day.plusDays(3), null, 4, "private-record", 0);
        return new MarinadeModels.SavedReport(record, new MarinadeModels.Report(
                List.of(new MarinadeModels.Item("鸡腿", "个", "")),
                List.of(new MarinadeModels.Day(day, true, null), new MarinadeModels.Day(day.plusDays(1), true, List.of("10")),
                        new MarinadeModels.Day(day.plusDays(2), true, List.of("0")),
                        new MarinadeModels.Day(day.plusDays(3), true, List.of("-1"))), List.of(), List.of()));
    }

    @Test
    void streamingDeepSeekReleasesSlotsOnCancelAndRejectsTruncation() throws Exception {
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new AtomicInteger();
        var release = new CountDownLatch(1);
        var request = new AtomicReference<String>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            receiver.setExecutor(executor);
            receiver.createContext("/", exchange -> {
                try (exchange) {
                    int index = requests.incrementAndGet();
                    request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                    exchange.sendResponseHeaders(200, 0);
                    var output = exchange.getResponseBody();
                    output.write(chunk("第一段", null));
                    output.flush();
                    if (index <= 4) {
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    output.write(chunk("第二段sk-", null));
                    output.write(chunk("a".repeat(32) + "。", index == 5 ? "stop" : "length"));
                    output.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                }
            });
            receiver.start();
            try {
                var builder = DeepSeekApi.builder().baseUrl("http://127.0.0.1:" + receiver.getAddress().getPort());
                var service = new AnalysisService(json, "fixture-key", "deepseek-v4-pro", true, builder);
                var facts = AnalysisFacts.inventory(ledger());
                var first = new CountDownLatch(4);
                var stop = Sinks.<Void>empty();
                var jobs = new java.util.ArrayList<java.util.concurrent.Future<AnalysisReport>>();
                for (int i = 1; i <= 4; i++) {
                    var pending = new AiConversationService.Pending(new Scope(i, 1, "inventory"), facts,
                            UUID.randomUUID(), 1, "盘点复核", List.of());
                    jobs.add(executor.submit(() -> service.stream(pending, text -> first.countDown(), stop.asMono())));
                }
                assertThat(first.await(8, TimeUnit.SECONDS)).isTrue();
                assertThat(json.readTree(request.get()).path("stream").asBoolean()).isTrue();
                assertThat(service.generate(1, facts, "盘点", List.of()).notice()).contains("进行");
                assertThat(service.generate(5, facts, "盘点", List.of()).notice()).contains("繁忙");
                stop.tryEmitEmpty();
                stop.tryEmitEmpty();
                for (var job : jobs) assertThat(job.get(3, TimeUnit.SECONDS).analysis()).isEmpty();
                var pending = new AiConversationService.Pending(new Scope(1, 1, "inventory"), facts,
                        UUID.randomUUID(), 1, "盘点复核", List.of());
                var text = new StringBuilder();
                var result = service.stream(pending, text::append, Mono.never());
                assertThat(result.analysis()).isEqualTo("第一段第二段[已隐藏]。");
                assertThat(text.toString()).isEqualTo(result.analysis());
                var truncated = service.stream(pending, ignored -> { }, Mono.never());
                assertThat(truncated.analysis()).isEmpty();
                assertThat(truncated.retryable()).isTrue();
                assertThat(requests.get()).isEqualTo(6);
            } finally {
                release.countDown();
                receiver.stop(0);
            }
        }
    }

    private byte[] chunk(String text, String finish) {
        String reason = finish == null ? "null" : "\"" + finish + "\"";
        return """
                data: {"id":"demo","model":"deepseek-v4-pro","object":"chat.completion.chunk","created":123,"choices":[{"index":0,"delta":{"role":"assistant","content":"%s"},"finish_reason":%s}]}

                """.formatted(text, reason).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void hidesCredentialLikeTextBeforeSavingFactsOrModelOutput() {
        String token = "sk-" + "a".repeat(32);
        assertThat(AnalysisFacts.maskCredentials("物料 " + token + " 备注")).isEqualTo("物料 [已隐藏] 备注");
    }

    @Test
    void localStatisticsSeparateMissingValuesAndUseAdjustedDifference() {
        var service = new AnalysisService(json, "", "deepseek-v4-pro", true);
        var result = service.generate(1, AnalysisFacts.inventory(ledger()), "盘点复核", List.of());
        assertThat(result.facts().details()).singleElement().asString().contains("调整后差异 -3个");
        assertThat(result.facts().metrics().getLast().value()).isOne();
        assertThat(result.analysis()).isEmpty();
        assertThat(result.notice()).contains("尚未配置");
        var usage = service.generate(1, AnalysisFacts.marinade(marinade()), "腌制分析", List.of());
        assertThat(usage.facts().details()).singleElement().asString().contains("合计 9，日均 3，最高 10（2026-12-02），负值 1 天");
    }

    @Test
    void springAiCallsOnlyLocalStubWithMinimalFactsAndDoesNotRetryOrExposeErrors() throws Exception {
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var body = new AtomicReference<String>();
        var authorization = new AtomicReference<String>();
        var calls = new AtomicInteger();
        receiver.createContext("/", exchange -> {
            try (exchange) {
                body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                boolean ok = calls.incrementAndGet() <= 2;
                String output = ok ? """
                        {"id":"demo","model":"deepseek-v4-pro","object":"chat.completion","created":123,
                        "choices":[{"index":0,"message":{"role":"assistant","content":"请核对数量"},"finish_reason":"stop"}],
                        "usage":{"prompt_tokens":15,"completion_tokens":5,"total_tokens":20}}
                        """ : "private-upstream-error";
                var bytes = output.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(ok ? 200 : 503, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        receiver.start();
        try {
            var builder = DeepSeekApi.builder().baseUrl("http://127.0.0.1:" + receiver.getAddress().getPort());
            var inventory = AnalysisFacts.inventory(ledger());
            var consumption = AnalysisFacts.marinade(marinade());
            var disabled = new AnalysisService(json, "fixture-key", "deepseek-v4-pro", false, builder);
            for (var report : List.of(disabled.generate(1, inventory, "盘点复核", List.of()),
                    disabled.generate(1, consumption, "腌制分析", List.of()))) {
                assertThat(report.facts().details()).isNotEmpty();
                assertThat(report.analysis()).isEmpty();
                assertThat(report.notice()).contains("已关闭");
                assertThat(report.retryable()).isFalse();
            }
            assertThat(calls.get()).isZero();

            var service = new AnalysisService(json, "fixture-key", "deepseek-v4-pro", true, builder);
            assertThat(service.generate(1, inventory, "盘点复核", List.of()).analysis()).isEqualTo("请核对数量");
            assertThat(authorization.get()).isEqualTo("Bearer fixture-key");
            assertThat(body.get()).contains("deepseek-v4-pro", "调整后差异 -3个").doesNotContain("private-", "7654.32", "fixture-key");
            assertThat(service.generate(1, consumption, "腌制分析", List.of()).analysis()).isEqualTo("请核对数量");
            assertThat(body.get()).contains("日均 3").doesNotContain("private-");
            var previous = new Turn("盘点复核", "上次回答", "SUCCEEDED", day.atStartOfDay().atOffset(java.time.ZoneOffset.UTC));
            var unavailable = service.generate(1, inventory, "追问", List.of(previous));
            var messages = json.readTree(body.get()).path("messages");
            assertThat(messages.get(1).path("content").asString()).isEqualTo("盘点复核");
            assertThat(messages.get(2).path("role").asString()).isEqualTo("assistant");
            assertThat(messages.get(2).path("content").asString()).isEqualTo("上次回答");
            assertThat(messages.get(3).path("content").asString()).contains("追问", "调整后差异");
            assertThat(unavailable.analysis()).isEmpty();
            assertThat(unavailable.notice()).contains("重试").doesNotContain("private-");
            assertThat(calls.get()).isEqualTo(3);
        } finally {
            receiver.stop(0);
        }
    }
}
