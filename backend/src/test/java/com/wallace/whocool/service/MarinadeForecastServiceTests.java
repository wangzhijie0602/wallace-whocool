package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wallace.whocool.vo.MarinadeForecast.Input;
import com.wallace.whocool.vo.MarinadeForecast.Request;
import com.wallace.whocool.vo.MarinadeModels;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MarinadeForecastServiceTests {
    private static final LocalDate TARGET = LocalDate.of(2024, 3, 1);

    @Test
    void weeklyPatternWinsOnIdenticalHistoricalDatesWithoutUsingTarget() {
        var history = new HashMap<LocalDate, BigDecimal>();
        for (int i = 1; i <= 56; i++) history.put(TARGET.minusDays(i), BigDecimal.valueOf(i % 7 == 0 ? 14 : 0));
        history.put(TARGET, BigDecimal.valueOf(999));
        var line = MarinadeForecastService.line("辣肉", "包", TARGET, history, new Input(null, new BigDecimal("2.15")));
        assertThat(line.tests()).isEqualTo(28);
        assertThat(line.weekday().error()).isEqualTo("0");
        assertThat(line.recent().average()).isEqualTo("2");
        assertThat(line.recent().error()).isEqualTo("3.43");
        assertThat(line.prediction()).isEqualTo("14");
        assertThat(line.suggestion()).isEqualTo("11.9");
    }

    @Test
    void trendPrefersRecentAndMissingInventoryDoesNotMeanZero() {
        var history = new HashMap<LocalDate, BigDecimal>();
        for (int i = 1; i <= 56; i++) history.put(TARGET.minusDays(i), BigDecimal.valueOf(56 - i));
        var line = MarinadeForecastService.line("烤翅", "对", TARGET, history, new Input(null, null));
        assertThat(line.recent().error()).isEqualTo("4");
        assertThat(line.weekday().error()).isEqualTo("17.5");
        assertThat(line.prediction()).isEqualTo("52");
        assertThat(line.suggestion()).isNull();
    }

    @Test
    void sparseDataAllowsManualDemandWithoutInventingHistory() {
        var history = new HashMap<LocalDate, BigDecimal>();
        for (int i : new int[] {1, 2, 3, 4, 7, 14, 21}) history.put(TARGET.minusDays(i), BigDecimal.ZERO);
        var line = MarinadeForecastService.line("鸡腿", "个", TARGET, history, new Input(null, BigDecimal.ONE));
        assertThat(line.prediction()).isEqualTo("0");
        assertThat(line.suggestion()).isEqualTo("0");
        assertThat(line.tests()).isZero();
        assertThat(line.recent().error()).isNull();
        history.remove(TARGET.minusDays(2));
        var manual = MarinadeForecastService.line("鸡腿", "个", TARGET, history, new Input(new BigDecimal("3.1"), BigDecimal.ONE));
        assertThat(manual.prediction()).isNull();
        assertThat(manual.suggestion()).isEqualTo("3");
    }

    @Test
    void excludesPartialDayMissingNegativeAndUnresolvedSales() {
        var record = new MarinadeModels.Record(UUID.randomUUID(), TARGET.minusDays(7), TARGET.minusDays(1),
                OffsetDateTime.parse("2024-02-29T09:00:00+08:00"), 7, "记录", 0);
        var days = new ArrayList<MarinadeModels.Day>();
        for (int i = 1; i <= 7; i++) {
            days.add(new MarinadeModels.Day(TARGET.minusDays(i), false, i == 2 ? null : List.of(i == 3 ? "-1" : "2")));
        }
        var issue = new MarinadeModels.Issue(TARGET.minusDays(4), new SalesModels.Issue("x", "商品", BigDecimal.ONE, "缺配方"));
        var report = new MarinadeModels.Report(List.of(new MarinadeModels.Item("鸡腿", "个", "")), days, List.of(issue), List.of());
        var service = new MarinadeForecastService(null, null, JsonMapper.builder().build());
        var result = service.calculate(new MarinadeModels.SavedReport(record, report), new Request(0L, null, Map.of(), false));
        assertThat(result.target()).isEqualTo(TARGET);
        assertThat(result.incompleteDays()).isEqualTo(2);
        assertThat(result.issueDays()).isOne();
        assertThat(result.lines().getFirst().recent().count()).isEqualTo(3);
        assertThat(result.lines().getFirst().suggestion()).isNull();
    }
}
