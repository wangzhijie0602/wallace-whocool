package com.wallace.whocool.vo;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class MarinadeModels {
    private MarinadeModels() { }

    public record Item(String name, String unit, String rule) { }
    public record Day(LocalDate date, boolean cached, List<String> quantities) { }
    public record Issue(LocalDate date, SalesModels.Issue sale) { }
    public record Detail(LocalDate date, SalesModels.Consumption ingredient, String preparation,
            String quantity, String unit) { }
    public record Report(List<Item> items, List<Day> days, List<Issue> issues, List<Detail> details) { }
    public record Record(UUID id, LocalDate startDate, LocalDate endDate, OffsetDateTime savedAt, long lineCount,
            String name, long version) { }
    public record SavedReport(Record record, Report report) { }
}
