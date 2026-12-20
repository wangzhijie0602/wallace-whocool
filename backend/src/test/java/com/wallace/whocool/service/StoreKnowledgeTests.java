package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.StoreKnowledgeMapper;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.vo.ManyibaoAccountView;
import com.wallace.whocool.vo.StoreKnowledge.Document;
import com.wallace.whocool.vo.StoreKnowledge.Query;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StoreKnowledgeTests {
    private final StoreKnowledgeMapper mapper = mock(StoreKnowledgeMapper.class);
    private final ManyibaoAccountMapper accounts = mock(ManyibaoAccountMapper.class);
    private final AnalysisService model = mock(AnalysisService.class);
    private final StoreKnowledgeService service = new StoreKnowledgeService(mapper, accounts,
            mock(AccountAuthorization.class), model, JsonMapper.builder().build());

    private Query preview() {
        when(accounts.findView(1, 2)).thenReturn(mock(ManyibaoAccountView.class));
        var doc = new Document(UUID.randomUUID(), "东店", "内部资料", "设备清洁后填写登记表。", null, 1, null);
        when(mapper.active(eq(1L), eq(2L), any())).thenReturn(List.of(doc));
        var result = service.query(1, 2, new Query("设备清洁", null));
        verifyNoInteractions(model);
        return new Query("设备清洁", result.fingerprint());
    }

    @Test
    void acceptsOnlyValidSnippetNumbers() {
        var query = preview();
        for (String answer : List.of("1", "0", "2", "虚构的回答")) {
            when(model.generate(any(), any(), anyString(), eq(List.of()))).thenAnswer(call -> {
                AnalysisReport.Facts facts = call.getArgument(1);
                assertThat(facts.toString()).contains("登记表").doesNotContain("内部资料", "东店");
                return new AnalysisReport(facts, answer, "", false);
            });
            var result = service.query(1, 2, query);
            assertThat(result.answer()).isEqualTo("1".equals(answer) ? 1 : null);
            assertThat(result.toString()).doesNotContain("虚构的回答");
        }
    }

    @Test
    void deletionWhileModelIsRunningDiscardsTheAnswer() {
        var query = preview();
        when(model.generate(any(), any(), anyString(), anyList())).thenAnswer(call -> {
            when(mapper.active(eq(1L), eq(2L), any())).thenReturn(List.of());
            return new AnalysisReport(call.getArgument(1), "1", "", false);
        });
        assertThatThrownBy(() -> service.query(1, 2, query)).isInstanceOf(ApiException.class);
    }
}
