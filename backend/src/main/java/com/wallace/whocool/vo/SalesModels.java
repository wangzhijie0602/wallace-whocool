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
    public record Report(LocalDate startDate, LocalDate endDate, OffsetDateTime fetchedAt, List<Row> rows,
            @com.fasterxml.jackson.annotation.JsonIgnore String rawResponseJson) {
        public Report(LocalDate startDate,LocalDate endDate,OffsetDateTime fetchedAt,List<Row> rows) {
            this(startDate,endDate,fetchedAt,rows,null);
        }
    }
    public record Record(String id,LocalDate startDate,LocalDate endDate,OffsetDateTime fetchedAt,int lineCount) { }
    public record Material(String code,String name,String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity) { }
    public record Consumption(String productCode,String productName,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal salesQuantity,
            String materialCode,String materialName,String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal recipeQuantity,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity) { }
    public record Issue(String code,String name,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity,String reason) { }
    public record Category(String label,List<Row> rows,List<Material> materials,List<Consumption> details) { }
    public record Usage(List<Material> materials,List<Consumption> details,List<Issue> issues,List<Category> categories) { }
    public record Detail(Record record,List<Row> rows,Usage usage,String rawResponseJson) { }
}
