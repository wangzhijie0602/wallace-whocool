package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.controller.StoreComparisonController;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.DailyReportMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper.Period;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.OperatingAlertSamples.Item;
import com.wallace.whocool.service.OperatingAlertSamples.Sample;
import com.wallace.whocool.service.OperatingAlertSamples.Value;
import com.wallace.whocool.service.StoreComparisonService.Request;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.vo.ManyibaoAccountView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class StoreComparisonTests {
    private final LocalDate day = LocalDate.of(2026, 3, 1);
    private final Request request = new Request(List.of(10L, 20L, 30L), "inventory", day, day, true);
    private final AccessMapper access = mock(AccessMapper.class);
    private final ManyibaoAccountMapper accounts = mock(ManyibaoAccountMapper.class);
    private final DailyReportMapper records = mock(DailyReportMapper.class);
    private final OperatingAlertSamples samples = mock(OperatingAlertSamples.class);
    private final StoreComparisonService service = new StoreComparisonService(accounts, access, records,
            mock(SalesRecordMapper.class), samples);

    private void seed() {
        when(access.findUserPermissions(1)).thenReturn(List.of("ai:use", "inventory:access"));
        for (long account : request.accounts()) {
            when(accounts.findView(1, account)).thenReturn(mock(ManyibaoAccountView.class));
            String id = "台账" + account;
            when(records.inventory(1, account, day)).thenReturn(new DailyReportMapper.Source(id, null));
            var period = new Period(id, day, day);
            var item = new Item("内部编码", account == 30 ? "个" : "千克", "门店原始标识" + account);
            var values = Map.of(item, new Value("内部物料名", BigDecimal.valueOf(account)));
            when(samples.read(1, account, OperatingAlertRules.INVENTORY, period, true))
                    .thenReturn(new Sample(period, null, values));
        }
    }

    @Test
    void onlyLikeUnitsContributeAndModelDoesNotSeeNamesOrRecords() {
        seed();
        var summary = service.compare(1, request);
        assertThat(summary.excluded()).isOne();
        assertThat(summary.rows()).hasSize(1);
        assertThat(summary.rows().getFirst().median()).isEqualTo("15");
        assertThat(summary.rows().getFirst().points().getLast().value()).isNull();
        assertThat(service.facts(request, summary).toString()).contains("覆盖2店", "门店1为10")
                .doesNotContain("内部编码", "内部物料名", "台账", "原始标识", "门店3为");
    }

    @Test
    void revocationDuringGenerationRejectsTheEntireResultAndNeverUsesHistory() {
        seed();
        var model = mock(AnalysisService.class);
        var controller = new StoreComparisonController(service, model);
        when(model.generate(any(), any(), anyString(), eq(List.of()))).thenAnswer(call -> {
            when(accounts.findView(1, 20)).thenReturn(null);
            return new AnalysisReport(call.getArgument(1), "过期解读", "", false);
        });
        assertThatThrownBy(() -> controller.compare(new SessionPrincipal(1, "测试", 0), request))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(model).generate(any(), any(), anyString(), eq(List.of()));
    }
}
