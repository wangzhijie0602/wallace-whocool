package com.wallace.whocool.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.wallace.whocool.common.PlainDecimalSerializer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import tools.jackson.databind.annotation.JsonSerialize;

public final class ScrapModels {
    private ScrapModels() { }
    public record Bill(String id, String storeId, String storeName, String billNo, LocalDate billDate,
            String status, String reason, @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal amount) {
        public Bill {
            status=switch(status==null?"":status.strip()) {
                case "approving" -> "审核中";
                case "reviewing" -> "督导审批中";
                case "approved" -> "督导审批通过";
                default -> status;
            };
            if (awaitingAmounts(status)) amount=null;
        }
        public static boolean awaitingAmounts(String status) { return status!=null && ("approving".equalsIgnoreCase(status.strip()) || "审核中".equals(status.strip())); }
        @JsonIgnore public boolean awaitingAmounts() { return awaitingAmounts(status); }
    }
    public record Line(String id, String materialId, String code, String name, String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal price,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal amount) {
        public Line withoutAmounts() { return new Line(id,materialId,code,name,unit,quantity,null,null); }
    }
    public record Detail(Bill info, List<Line> lines, @JsonIgnore String rawResponseJson) {
        public Detail { if (info!=null && info.awaitingAmounts() && lines!=null) lines=lines.stream().map(Line::withoutAmounts).toList(); }
        @JsonIgnore public boolean cacheable() {
            return info!=null && !info.awaitingAmounts() && lines!=null && !lines.isEmpty();
        }
    }
    public record Material(String id, String code, String name, String unit) { }
    public record Catalog(List<Material> items, @JsonIgnore String rawResponseJson) { }
    public record Cached(String id,String storeId,String storeName,String billNo,LocalDate billDate,
            String status,String reason,BigDecimal amount,String rawDetailJson,OffsetDateTime fetchedAt) {
        public Bill info() { return new Bill(id,storeId,storeName,billNo,billDate,status,reason,amount); }
    }
    public record Source(Bill info, List<Line> lines, OffsetDateTime fetchedAt, boolean previouslyCached) { }
    public record Goods(String materialId, String code, String name, String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal amount, int missingAmountLines) { }
    public record SavedRecord(long id, String name, long version, OffsetDateTime savedAt, LocalDate startDate,
            LocalDate endDate, int orderCount, int lineCount, List<String> billDates) { }

    public record Summary(int billCount, int lineCount, int cachedCount, int fetchedCount,
            List<Goods> goods, List<Source> sources) { }
}
