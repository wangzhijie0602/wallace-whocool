package com.wallace.whocool.entity;

import com.wallace.whocool.vo.DemandModels;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public record DemandDocument(long ownerId, long accountId, String remoteId, String storeId, String storeName,
        String billNo, String upBillNo, LocalDate deliverDate, String supplierId, String supplierName, String billType,
        String rawDetailJson, OffsetDateTime detailFetchedAt) {
    public DemandModels.Delivery info() {
        return new DemandModels.Delivery(remoteId,storeId,storeName,billNo,upBillNo,deliverDate,supplierId,supplierName,billType);
    }
}
