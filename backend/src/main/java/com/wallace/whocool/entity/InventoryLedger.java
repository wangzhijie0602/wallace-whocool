package com.wallace.whocool.entity;

import java.time.OffsetDateTime;
import java.time.LocalDate;

public record InventoryLedger(String id, long ownerId, long accountId, long documentId, String sourceJson,
        String inputsJson, long version, OffsetDateTime createdAt, OffsetDateTime updatedAt,
        String name, LocalDate inventoryDate, String module) { }
