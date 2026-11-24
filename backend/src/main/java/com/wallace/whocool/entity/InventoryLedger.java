package com.wallace.whocool.entity;

import java.time.OffsetDateTime;
import java.time.LocalDate;

public record InventoryLedger(String id, long ownerId, long accountId, long documentId, String rawSourceJson,
        String inputsJson, long version, OffsetDateTime createdAt, OffsetDateTime updatedAt,
        String name, LocalDate inventoryDate, String module,String sourceStoreId,String sourceRemoteId,String sourceStoreName,
        String remarksJson) { }
