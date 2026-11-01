export type ShiftColor = 'green' | 'blue' | 'amber' | 'purple' | 'rose' | 'slate'
export interface ScheduleEmployee { id: string; name: string; position: string; number: string }
export interface ScheduleShift { id: string; name: string; startTime: string; endTime: string; breakMinutes: number; color: ShiftColor }
export interface ScheduleSegment {
  id: string; startMinute: number; endMinute: number; breakMinutes: number; label: string; color: ShiftColor; note: string
}
export interface ScheduleCell { employeeId: string; date: string; shiftIds: string[]; rest: boolean; note: string; segments?: ScheduleSegment[] }
export interface ScheduleContent { employees: ScheduleEmployee[]; shifts: ScheduleShift[]; cells: ScheduleCell[]; note: string }
export interface ScheduleRecord {
  id: string; name: string; version: number; startDate: string; endDate: string; status: 'DRAFT' | 'PUBLISHED'
  employeeCount: number; assignedDays: number; plannedMinutes: number; createdAt: string; updatedAt: string
}
export interface ScheduleDetail { record: ScheduleRecord; content: ScheduleContent }
export interface CreateSchedule { name: string; startDate: string; endDate: string; content?: ScheduleContent }
export type ScheduleCopyTargetSave =
  | { kind: 'existing'; record: ScheduleRecord; content: ScheduleContent }
  | { kind: 'new'; name: string; startDate: string; endDate: string; content: ScheduleContent }
