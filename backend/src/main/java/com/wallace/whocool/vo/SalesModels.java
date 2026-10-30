package com.wallace.whocool.vo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import com.wallace.whocool.common.PlainDecimalSerializer;
import tools.jackson.databind.annotation.JsonSerialize;

public final class SalesModels {
    private SalesModels() { }
    public record Row(String code, String name,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity) { }
    public record Report(LocalDate startDate, LocalDate endDate, OffsetDateTime fetchedAt, List<Row> rows) { }
}
