<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElPagination } from 'element-plus'
import type { WorkHoursDetail, WorkHoursPerson } from '../types/work-hours'

const props = defineProps<{ report: WorkHoursDetail }>()
type Tab = 'summary' | 'subsidy' | 'night' | 'triple' | 'daily' | 'pairs' | 'anomalies' | 'source'
type DisplayRow = Record<string, string | number>
const tab = ref<Tab>('summary'), query = ref(''), page = ref(1), matrixPage = ref(1)
const calculation = computed(() => props.report.calculation)
const hasTriple = computed(() => calculation.value.tripleDates.length > 0)
const tabs = computed(() => [
  { id: 'summary' as Tab, label: '工时汇总' }, { id: 'subsidy' as Tab, label: '高低温补贴' },
  { id: 'night' as Tab, label: '夜宵工时' }, ...(hasTriple.value ? [{ id: 'triple' as Tab, label: '三薪工时' }] : []),
  { id: 'daily' as Tab, label: '每日工时' }, { id: 'pairs' as Tab, label: '配对明细' },
  { id: 'anomalies' as Tab, label: `异常打卡（${props.report.record.anomalyCount}）` }, { id: 'source' as Tab, label: '原始记录' },
])
const title = computed(() => tabs.value.find(item => item.id === tab.value)?.label || '工时汇总')
const dateTime = (value: string) => value.replace('T', ' ')
const personKey = (person: WorkHoursPerson) => JSON.stringify([person.name, person.userId, person.department])
const identity = (person: WorkHoursPerson): DisplayRow => ({ name: person.name, userId: person.userId, department: person.department || '—' })
const common = [{ key: 'name', label: '姓名' }, { key: 'userId', label: 'UserId' }, { key: 'department', label: '部门' }]
const hoursColumn = { key: 'hours', label: '计薪工时（小时）' }
const columns = computed(() => {
  const suffix = {
    summary: [hoursColumn, { key: 'nightHours', label: '夜宵工时（小时）' }, ...(hasTriple.value ? [{ key: 'tripleHours', label: '三薪工时（小时）' }] : [])],
    subsidy: [{ key: 'subsidyDays', label: '补贴天数' }, { key: 'standard', label: '补贴标准（元/天）' }, { key: 'subsidyAmount', label: '补贴金额（元）' }, { key: 'subsidyDates', label: '补贴日期' }],
    night: [{ key: 'date', label: '考勤日期' }, { key: 'rawHours', label: '00–06 原始时长（小时）' }, hoursColumn, { key: 'segments', label: '覆盖时段' }],
    triple: [{ key: 'date', label: '三薪日期' }, { key: 'rawHours', label: '原始时长（小时）' }, hoursColumn, { key: 'segments', label: '覆盖时段' }],
    daily: [{ key: 'date', label: '考勤日期' }, { key: 'punchCount', label: '打卡次数' }, { key: 'pairCount', label: '配对组数' }, { key: 'rawHours', label: '原始时长（小时）' }, hoursColumn, { key: 'subsidyDays', label: '补贴天数' }, { key: 'punches', label: '当天全部打卡' }],
    pairs: [{ key: 'date', label: '考勤日期' }, { key: 'number', label: '组次' }, { key: 'start', label: '上班时间' }, { key: 'end', label: '下班时间' }, { key: 'hours', label: '时长（小时）' }],
    anomalies: [{ key: 'date', label: '考勤日期' }, { key: 'unmatched', label: '未成对时间' }, { key: 'reason', label: '原因' }, { key: 'punches', label: '当天全部打卡' }],
    source: [{ key: 'attendanceDate', label: '考勤日期' }, { key: 'punchTime', label: '考勤时间' }, { key: 'sourceRow', label: '原始行号' }],
  }
  return [...common, ...suffix[tab.value]]
})
const rows = computed<DisplayRow[]>(() => {
  const data = calculation.value
  switch (tab.value) {
    case 'summary': return data.employees.map(row => ({ ...identity(row.employee), hours: row.hours, nightHours: row.nightHours, tripleHours: row.tripleHours }))
    case 'subsidy': return data.employees.map(row => ({ ...identity(row.employee), subsidyDays: row.subsidyDays, standard: 3, subsidyAmount: row.subsidyAmount, subsidyDates: row.subsidyDates.join('、') || '—' }))
    case 'night': case 'triple': return data[tab.value].map(row => ({ ...identity(row.employee), date: row.date, rawHours: row.rawHours, hours: row.hours, segments: row.segments.map(segment => `${dateTime(segment.start)} 至 ${dateTime(segment.end)}`).join('\n') || '—' }))
    case 'daily': return data.daily.map(row => ({ ...identity(row.employee), date: row.date, punchCount: row.punchCount, pairCount: row.pairCount, rawHours: row.rawHours, hours: row.hours, subsidyDays: row.subsidyDays, punches: row.punches.map(dateTime).join('\n') }))
    case 'pairs': return data.pairs.map(row => ({ ...identity(row.employee), date: row.date, number: row.number, start: dateTime(row.start), end: dateTime(row.end), hours: row.hours }))
    case 'anomalies': return data.anomalies.map(row => ({ ...identity(row.employee), date: row.date, unmatched: dateTime(row.unmatched), reason: '当天打卡为奇数条，最后一条未参与配对', punches: row.punches.map(dateTime).join('\n') }))
    case 'source': return data.punches.map(row => ({ ...identity(row.employee), attendanceDate: row.attendanceDate, punchTime: dateTime(row.punchTime), sourceRow: row.sourceRow }))
  }
})
const matches = (person: WorkHoursPerson) => !query.value.trim() || [person.name, person.userId, person.department].some(value => value.toLocaleLowerCase().includes(query.value.trim().toLocaleLowerCase()))
const filteredRows = computed(() => rows.value.filter(row => !query.value.trim() || ['name', 'userId', 'department'].some(key => String(row[key]).toLocaleLowerCase().includes(query.value.trim().toLocaleLowerCase()))))
const visibleRows = computed(() => filteredRows.value.slice((page.value - 1) * 50, page.value * 50))
const rule = computed(() => ({
  summary: '各日计薪工时之和。每天按打卡排序配对，累计后向下取整到 0.5 小时。',
  subsidy: '每日原始工时满 4 小时计 1 天，补贴标准为 3 元/人/天。',
  night: '有效配对与 00:00–06:00 的交集，每日向下取整到 0.5 小时。跨夜仍归原考勤日期，无工时计 0。',
  triple: '所选自然日 00:00–24:00 的实际工时，包含前一天跨夜进入的时段。每日向下取整到 0.5 小时，未乘以 3。',
  daily: '按姓名、UserId、部门及考勤日期分组，排序后两两配对。跨夜仍归原考勤日期。',
  pairs: '每对时长保留两位小数，重复打卡保留；未成对的最后一条不计入工时。',
  anomalies: '仅列出奇数条打卡中未成对的最后一条，该员工当天其他有效配对照常计算。',
  source: '保存的原始考勤记录，行号对应上传 Excel 的“原始记录”工作表。',
})[tab.value])
const matrix = computed(() => {
  if (!['summary', 'night', 'triple'].includes(tab.value)) return null
  const dates = tab.value === 'triple' ? calculation.value.tripleDates : calculation.value.dates
  const source = tab.value === 'summary' ? calculation.value.daily : tab.value === 'night' ? calculation.value.night : calculation.value.triple
  const values = new Map<string, Map<string, number>>()
  for (const row of source) {
    const key = personKey(row.employee)
    if (!values.has(key)) values.set(key, new Map())
    values.get(key)!.set(row.date, row.hours)
  }
  const employees = calculation.value.employees.filter(row => matches(row.employee))
  return { dates, total: employees.length, rows: employees.slice((matrixPage.value - 1) * 50, matrixPage.value * 50).map(row => ({
    employee: row.employee, hours: dates.map(date => values.get(personKey(row.employee))?.get(date) ?? 0),
    total: tab.value === 'summary' ? row.hours : tab.value === 'night' ? row.nightHours : row.tripleHours,
  })) }
})
watch([tab, query], () => { page.value = 1; matrixPage.value = 1 })
watch(() => props.report.record.id, () => { tab.value = 'summary'; query.value = ''; page.value = 1; matrixPage.value = 1 })
</script>

<template>
  <div class="hours-result-tabs" role="tablist" aria-label="工时结果分类">
    <button v-for="item in tabs" :id="`hours-tab-${item.id}`" :key="item.id" type="button" role="tab" :aria-selected="tab === item.id" aria-controls="hours-result-panel" :class="{ active: tab === item.id }" @click="tab = item.id">{{ item.label }}</button>
  </div>
  <div class="hours-result-toolbar"><label for="hours-search">查找员工 <input id="hours-search" v-model="query" type="search" placeholder="姓名、UserId 或部门" /></label><span class="muted">{{ filteredRows.length }} 条</span></div>
  <div id="hours-result-panel" role="tabpanel" :aria-labelledby="`hours-tab-${tab}`">
    <p class="hours-result-rule">{{ rule }}</p>
    <p v-if="tab === 'triple'" class="muted">三薪日期：{{ calculation.tripleDates.join('、') }}</p>
    <div v-if="visibleRows.length" class="hours-result-scroll" tabindex="0" :aria-label="`${title}表格滚动区域`">
      <table class="data-table hours-result-table" :aria-label="title">
        <thead><tr><th v-for="column in columns" :key="column.key" scope="col">{{ column.label }}</th></tr></thead>
        <tbody><tr v-for="(row, index) in visibleRows" :key="index"><td v-for="column in columns" :key="column.key" :class="{ 'hours-long-cell': ['punches', 'segments', 'subsidyDates', 'reason'].includes(column.key) }">{{ row[column.key] }}</td></tr></tbody>
      </table>
    </div>
    <p v-else class="hours-result-empty">{{ tab === 'anomalies' && !query ? '没有未成对的异常打卡。' : '没有匹配的记录。' }}</p>
    <ElPagination v-if="filteredRows.length > 50" layout="total, prev, pager, next" :total="filteredRows.length" :page-size="50" v-model:current-page="page" />
    <template v-if="matrix && matrix.rows.length">
      <h3 class="hours-matrix-title">每日{{ tab === 'night' ? '夜宵' : tab === 'triple' ? '三薪' : '' }}计薪工时（小时）</h3>
      <div class="hours-result-scroll" tabindex="0" aria-label="每日工时矩阵滚动区域">
        <table class="data-table hours-result-table hours-matrix" aria-label="每日计薪工时矩阵">
          <thead><tr><th scope="col">姓名</th><th scope="col">UserId</th><th scope="col">部门</th><th v-for="date in matrix.dates" :key="date" scope="col">{{ date }}</th><th scope="col">合计</th></tr></thead>
          <tbody><tr v-for="row in matrix.rows" :key="personKey(row.employee)"><th scope="row">{{ row.employee.name }}</th><td>{{ row.employee.userId }}</td><td>{{ row.employee.department || '—' }}</td><td v-for="(value, index) in row.hours" :key="index">{{ value }}</td><td>{{ row.total }}</td></tr></tbody>
        </table>
      </div>
      <ElPagination v-if="matrix.total > 50" layout="total, prev, pager, next" :total="matrix.total" :page-size="50" v-model:current-page="matrixPage" />
    </template>
  </div>
</template>

<style scoped>
.hours-result-tabs { display: flex; gap: 8px; overflow-x: auto; padding-bottom: 12px; border-bottom: 1px solid #e0e7df; }
.hours-result-tabs button { flex-shrink: 0; padding: 10px 16px; border: 1px solid transparent; border-radius: 7px; background: transparent; color: #6b7d73; font: inherit; font-size: 14px; cursor: pointer; }
.hours-result-tabs button.active { background: #eaf3ed; color: #25675a; border-color: #c7dccd; font-weight: 600; }
.hours-result-toolbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 16px; margin-top: 22px; }
.hours-result-toolbar label { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; font-size: 14px; }
.hours-result-toolbar input { min-width: 200px; max-width: 100%; padding: 10px 12px; border: 1px solid #d4dfd5; border-radius: 7px; font: inherit; }
.hours-result-rule { margin: 20px 0; color: #6b7d73; font-size: 13px; line-height: 1.8; }
.hours-result-scroll { max-width: 100%; overflow: auto; border: 1px solid #e0e7df; border-radius: 8px; }
.hours-result-table { width: 100%; border-collapse: collapse; font-size: 14px; }
.hours-result-table th, .hours-result-table td { text-align: center; white-space: nowrap; }
.hours-result-table th { background: #f5f8f3; font-weight: 600; }
.hours-result-table th, .hours-result-table td { padding: 13px 16px; border-bottom: 1px solid #e7ede8; }
.hours-result-table tbody tr:last-child td, .hours-result-table tbody tr:last-child th { border-bottom: 0; }
.hours-result-table td.hours-long-cell { white-space: pre-line; min-width: 220px; max-width: 420px; overflow-wrap: anywhere; line-height: 1.8; }
.hours-matrix { width: max-content; min-width: 100%; }
.hours-matrix th, .hours-matrix td { min-width: 105px; }
.hours-matrix-title { margin-top: 30px; font-size: 16px; }
.hours-result-empty { text-align: center; padding: 35px 12px; color: #6b7d73; }
.el-pagination { margin-top: 20px; max-width: 100%; overflow-x: auto; }
</style>
