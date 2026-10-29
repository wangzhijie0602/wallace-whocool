package com.wallace.whocool.entity;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record InventoryDocument(long id, long ownerId, long accountId, String remoteId, String storeId,
        String storeName, String orgCode, LocalDate busiDate, String billNo, String status, String rawDetailJson,
        OffsetDateTime fetchedAt, OffsetDateTime detailFetchedAt) { }
