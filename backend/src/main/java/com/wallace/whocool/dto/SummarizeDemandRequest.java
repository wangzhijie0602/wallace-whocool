package com.wallace.whocool.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SummarizeDemandRequest(@NotEmpty @Size(max=15000) List<@NotNull @Pattern(regexp="(driver:)?[0-9]{1,32}") String> deliveryIds) { }
