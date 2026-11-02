export interface WorkHoursPerson { name: string; userId: string; department: string }
export interface WorkHoursRecord {
  id: string; name: string; version: number; sourceFilename: string
  startDate: string; endDate: string; recordCount: number; employeeCount: number
  totalHours: number; nightHours: number; tripleHours: number; subsidyDays: number; anomalyCount: number
  createdAt: string; updatedAt: string
}
export interface WorkHoursPunch { sourceRow: number; employee: WorkHoursPerson; attendanceDate: string; punchTime: string }
export interface WorkHoursEmployee {
  employee: WorkHoursPerson; hours: number; nightHours: number; tripleHours: number
  subsidyDays: number; subsidyAmount: number; subsidyDates: string[]
}
export interface WorkHoursDaily {
  employee: WorkHoursPerson; date: string; punchCount: number; pairCount: number; rawHours: number
  hours: number; subsidyDays: number; punches: string[]
}
export interface WorkHoursWindow {
  employee: WorkHoursPerson; date: string; rawHours: number; hours: number
  segments: { start: string; end: string }[]
}
export interface WorkHoursHourlyRate { employee: WorkHoursPerson; rate: string; manager?: boolean }
export interface WorkHoursHourlyRates { hourlyRates: WorkHoursHourlyRate[]; hourlyRatesVersion: number; subsidyStandard?: string }
export interface WorkHoursDetail {
  hourlyRates?: WorkHoursHourlyRate[]
  hourlyRatesVersion?: number
  subsidyStandard?: string
  record: WorkHoursRecord
  calculation: {
    ruleVersion: string; dates: string[]; tripleDates: string[]; employees: WorkHoursEmployee[]
    daily: WorkHoursDaily[]; night: WorkHoursWindow[]; triple: WorkHoursWindow[]
    pairs: { employee: WorkHoursPerson; date: string; number: number; start: string; end: string; hours: number }[]
    anomalies: { employee: WorkHoursPerson; date: string; unmatched: string; punches: string[] }[]
    punches: WorkHoursPunch[]
  }
}
