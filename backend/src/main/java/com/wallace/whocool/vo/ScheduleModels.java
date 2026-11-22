package com.wallace.whocool.vo;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ScheduleModels {
    private ScheduleModels() { }

    public record Employee(String id, String name, String position, String number) { }
    public record Shift(String id, String name, String startTime, String endTime, int breakMinutes, String color) { }
    /** 相对归属日零点的分钟数；endMinute 可以进入次日，支持独立调整每一段工作。 */
    public record Segment(String id, int startMinute, int endMinute, int breakMinutes, String label, String color, String note) { }
    /** 日期为上班归属日；rest 区分明确休息与尚未安排。 */
    public record Cell(String employeeId, LocalDate date, List<String> shiftIds, boolean rest, String note, List<Segment> segments) {
        /**
         * 旧快照省略时段时按空列表处理。保留显式的空元素，由排班校验返回业务错误。
         */
        public Cell {
            segments = segments == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(segments));
        }
        public Cell(String employeeId, LocalDate date, List<String> shiftIds, boolean rest, String note) {
            this(employeeId, date, shiftIds, rest, note, List.of());
        }
    }
    public record Content(List<Employee> employees, List<Shift> shifts, List<Cell> cells, String note) { }
    public record Create(String name, LocalDate startDate, LocalDate endDate, Content content) { }
    public record Save(String name, Long version, String status, Content content) { }
    public record Summary(String id, String name, long version, LocalDate startDate, LocalDate endDate,
            String status, int employeeCount, int assignedDays, int plannedMinutes,
            OffsetDateTime createdAt, OffsetDateTime updatedAt) { }
    public record Detail(Summary record, Content content) { }
}
