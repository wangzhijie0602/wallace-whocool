package com.wallace.whocool.dto;

import jakarta.validation.constraints.*;
import java.util.List;

public record SummarizeScrapRequest(@NotEmpty @Size(max=15000) List<@NotNull @Pattern(regexp="[0-9]{1,32}") String> billIds) { }
