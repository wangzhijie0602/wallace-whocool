package com.wallace.whocool.vo;

import com.wallace.whocool.common.PlainDecimalSerializer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import tools.jackson.databind.annotation.JsonSerialize;

public final class DemandModels {
    public static final String DRIVER_PREFIX = "driver:";
    private DemandModels() { }
    public record Delivery(String id, String storeId, String storeName, String billNo, String upBillNo,
            LocalDate deliverDate, String supplierId, String supplierName, String billType) {
        public boolean usesDriverDetails() { return id.startsWith(DRIVER_PREFIX); }
        public boolean usesMergedDetails() {
            return upBillNo.startsWith("YH") || upBillNo.startsWith("YS");
        }
    }
    public record LedgerFields(List<String> key, String createTime, BigDecimal quantity, String quantityUnit, String batchNumber) { }
    public record LedgerRow(String purchaseDate, String productName, String specification,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity,
            String quantityUnit, String supplier, String phone, String batchNumber, String storageCondition) { }
    public record LedgerMissing(String materialId, String productName, int count, String deliveryCode) { }
    public record Ledger(List<LedgerRow> frozen, List<LedgerRow> dry, List<LedgerMissing> unclassified) { }
    public record Line(String id, String code, String name, String specification, String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal requireQty,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal price,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal amount, String materialId, String supplierName,
            String deliveryBillNo, @com.fasterxml.jackson.annotation.JsonIgnore LedgerFields ledger) {
        public Line {
            materialId=java.util.Objects.requireNonNullElse(materialId,"");
            supplierName=java.util.Objects.requireNonNullElse(supplierName,"");
            deliveryBillNo=java.util.Objects.requireNonNullElse(deliveryBillNo,"");
        }
        public Line withLedger(LedgerFields fields) {
            return new Line(id,code,name,specification,unit,quantity,requireQty,price,amount,materialId,supplierName,deliveryBillNo,fields);
        }
        public Line(String id,String code,String name,String specification,String unit,BigDecimal quantity,
                BigDecimal requireQty,BigDecimal price,BigDecimal amount,String materialId,String supplierName,LedgerFields ledger) {
            this(id,code,name,specification,unit,quantity,requireQty,price,amount,materialId,supplierName,"",ledger);
        }
        public Line(String id,String code,String name,String specification,String unit,BigDecimal quantity,
                BigDecimal requireQty,BigDecimal price,BigDecimal amount,String materialId,String supplierName) {
            this(id,code,name,specification,unit,quantity,requireQty,price,amount,materialId,supplierName,null);
        }
        public Line(String id,String code,String name,String specification,String unit,BigDecimal quantity,
                BigDecimal requireQty,BigDecimal price,BigDecimal amount) {
            this(id,code,name,specification,unit,quantity,requireQty,price,amount,"","");
        }
    }
    public record Detail(Delivery info, List<Line> lines, @com.fasterxml.jackson.annotation.JsonIgnore String rawResponseJson) {
        public Detail(Delivery info,List<Line> lines) {this(info,lines,null);}
    }
    public record CachedDetail(Detail detail, OffsetDateTime fetchedAt, boolean shared) { }
    public record Conversion(String deliveryCode, String materialCode, String materialName, String standardUnit,
            String deliveryUnit, BigDecimal conversionFactor, String conversionUnit) { }
    public record Mapping(String materialCode, String materialName, String standardUnit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal factor, String conversionUnit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity, String status, String correction) {
        public Mapping(String materialCode,String materialName,String standardUnit,BigDecimal factor,String conversionUnit,BigDecimal quantity,String status) {
            this(materialCode,materialName,standardUnit,factor,conversionUnit,quantity,status,"");
        }
    }
    public record Goods(String code, String name, String specification, String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity, int missingQuantityLines, Mapping mapping,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal price,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal amount, boolean priceVaries,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal unitPrice) { }
    public record Stock(String code, String name, String unit,
            @JsonSerialize(using=PlainDecimalSerializer.class) BigDecimal quantity, int issueLines) { }
    public record Source(Delivery info, OffsetDateTime fetchedAt, boolean previouslyCached, List<Line> lines) { }
    public record Summary(int orderCount, int deliveryCount, int lineCount, int cachedCount, int fetchedCount,
            List<Goods> goods, List<Stock> stock, List<Source> sources) { }
    public record SavedRecord(long id, String name, long version, OffsetDateTime savedAt, LocalDate startDate, LocalDate endDate,
            int orderCount, int lineCount, List<String> deliveryDates) { }
    public record Snapshot(Summary summary, Ledger ledger) { }
}
