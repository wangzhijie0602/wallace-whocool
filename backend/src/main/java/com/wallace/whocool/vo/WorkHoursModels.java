package com.wallace.whocool.vo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

public final class WorkHoursModels {
    private WorkHoursModels() { }

    public record Person(String name, String userId, String department) { }
    public record Punch(int sourceRow, Person employee, LocalDate attendanceDate, LocalDateTime punchTime) { }
    public record EmployeeTotal(Person employee, double hours, double nightHours, double tripleHours,
                                int subsidyDays, int subsidyAmount, List<LocalDate> subsidyDates) { }
    public record Daily(Person employee, LocalDate date, int punchCount, int pairCount, double rawHours,
                        double hours, int subsidyDays, List<LocalDateTime> punches) { }
    public record Segment(LocalDateTime start, LocalDateTime end) { }
    public record Window(Person employee, LocalDate date, double rawHours, double hours, List<Segment> segments) { }
    public record Pair(Person employee, LocalDate date, int number, LocalDateTime start, LocalDateTime end, double hours) { }
    public record Anomaly(Person employee, LocalDate date, LocalDateTime unmatched, List<LocalDateTime> punches) { }
    public record Calculation(String ruleVersion, List<LocalDate> dates, List<LocalDate> tripleDates,
                              List<EmployeeTotal> employees, List<Daily> daily, List<Window> night,
                              List<Window> triple, List<Pair> pairs, List<Anomaly> anomalies, List<Punch> punches) { }
    public record Record(String id, String name, long version, String sourceFilename, LocalDate startDate,
                         LocalDate endDate, int recordCount, int employeeCount, double totalHours,
                         double nightHours, double tripleHours, int subsidyDays, int anomalyCount,
                         OffsetDateTime createdAt, OffsetDateTime updatedAt) { }
    public record HourlyRate(Person employee, String rate, Boolean manager) {
        public HourlyRate { manager = Boolean.TRUE.equals(manager); }
        public HourlyRate(Person employee, String rate) { this(employee, rate, false); }
    }
    public record HourlyRates(List<HourlyRate> hourlyRates, long hourlyRatesVersion, String subsidyStandard) { }
    public record Detail(Record record, Calculation calculation, List<HourlyRate> hourlyRates, long hourlyRatesVersion, String subsidyStandard) {
        public Detail(Record record, Calculation calculation) { this(record, calculation, List.of(), 0, "3"); }
    }
}
