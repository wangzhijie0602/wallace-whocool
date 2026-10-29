package com.wallace.whocool.vo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.annotation.JsonSerialize;
import com.wallace.whocool.common.PlainDecimalSerializer;

/** 盘点接口的规范化数据；不包含上游 token、密码或请求签名。 */
public final class InventoryModels {
    private InventoryModels() { }
    public record Summary(String remoteId, String storeId, String storeName, String orgCode,
                          LocalDate busiDate, String billNo, String status, @com.fasterxml.jackson.annotation.JsonIgnore String rawResponseJson) {
        public Summary(String remoteId,String storeId,String storeName,String orgCode,LocalDate busiDate,String billNo,String status) {
            this(remoteId,storeId,storeName,orgCode,busiDate,billNo,status,null);
        }
    }
    public record Material(int index, String code, String name, String unit,
                           @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal factQty,
                           @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal theryQty,
                           @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal adjustedQty,
                           @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal accQty) { }
    public record Snapshot(Summary info, List<Material> rows, @com.fasterxml.jackson.annotation.JsonIgnore String rawResponseJson) {
        public Snapshot(Summary info,List<Material> rows) {this(info,rows,null);}
    }
    public record Document(long id, long accountId, String remoteId, String storeId, String storeName,
                           String orgCode, LocalDate busiDate, String billNo, String status,
                           boolean hasDetails, OffsetDateTime fetchedAt, List<LedgerLink> ledgers) { }
    public record LedgerLink(String id, String name) { }
    public record DocumentLedgerLink(long documentId, String id, String name) { }
    public record AccountStore(long accountId, String storeName) { }
    public record LedgerSummary(String id, long accountId, long documentId, long version,
                                OffsetDateTime createdAt, OffsetDateTime updatedAt, String name,
                                LocalDate inventoryDate, String module) { }
    public record LedgerRow(Material source,
                            @JsonSerialize(contentUsing=PlainDecimalSerializer.class) Map<String, BigDecimal> inputs,
                            @JsonSerialize(contentUsing=PlainDecimalSerializer.class) Map<String, BigDecimal> calculated,
                            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal referencePrice) {
        public LedgerRow(Material source,Map<String,BigDecimal> inputs,Map<String,BigDecimal> calculated) {this(source,inputs,calculated,null);}
    }
    public record Ledger(String id, long accountId, long documentId, long version, Summary info,
                          String period, List<LedgerRow> rows, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                          String name, LocalDate inventoryDate, String module) { }
}
