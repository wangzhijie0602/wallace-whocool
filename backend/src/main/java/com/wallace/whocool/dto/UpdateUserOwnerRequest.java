package com.wallace.whocool.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record UpdateUserOwnerRequest(@NotNull @Positive Long ownerId) {
}
