<script setup lang="ts">
import { computed, onBeforeUnmount, ref, useId } from 'vue'
import { ElAlert, ElButton } from 'element-plus'
import type { SavedMarinadeReport } from '../api/marinade'
import { marinadeWeeks, weekdayLabel } from '../utils/marinade-weeks'
import MarinadeTrend from './MarinadeTrend.vue'
import { useMediaQuery } from '../composables/useMediaQuery'

const props = defineProps<{ result: SavedMarinadeReport; fromHistory?: boolean }>()
const report = computed(() => props.result.report)
const packagedItems = computed(() => report.value.items.filter(item => item.unit === '包'))
const compact = useMediaQuery('(max-width: 760px)')
const weeks = computed(() => marinadeWeeks(report.value.days, compact.value))
const cachedDays = computed(() => report.value.days.filter(day => day.cached).length)
const tabs = computed(() => [
  { id: 'consumption', label: '每日消耗' },
  { id: 'trend', label: '消耗趋势' },
  { id: 'issues', label: `待核对销售（${report.value.issues.length}）` },
  { id: 'conversion', label: '换算说明' },
] as const)
const selectedTab = ref<(typeof tabs.value)[number]['id']>('consumption')
const tabId = useId()
const savedAt = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' })
const exporting = ref(false), exportError = ref('')
let active = true
onBeforeUnmount(() => { active = false })

function moveTabFocus(event: KeyboardEvent) {
  const tablist = event.currentTarget as HTMLElement
  const buttons = [...tablist.querySelectorAll('button')]
  const selectedIndex = tabs.value.findIndex(tab => tab.id === selectedTab.value)
  let nextIndex: number
  switch (event.key) {
    case 'ArrowLeft': nextIndex = (selectedIndex + buttons.length - 1) % buttons.length; break
    case 'ArrowRight': nextIndex = (selectedIndex + 1) % buttons.length; break
    case 'Home': nextIndex = 0; break
    case 'End': nextIndex = buttons.length - 1; break
    default: return
  }
  event.preventDefault()
  selectedTab.value = tabs.value[nextIndex]!.id
  buttons[nextIndex]?.focus()
}

async function exportExcel() {
  const data = report.value
  if (!data.days.length || exporting.value) return
  exportError.value = ''
  exporting.value = true
  try {
    const { buildMarinadeWorkbook, downloadMarinadeWorkbook } = await import('../utils/marinade-export')
    const workbook = await buildMarinadeWorkbook(data)
    if (active && report.value === data) downloadMarinadeWorkbook(workbook, data)
  } catch {
    if (active && report.value === data) exportError.value = 'Excel 导出失败，请重试。'
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <div class="marinade-result">
    <div class="marinade-result-heading">
      <div v-if="fromHistory" class="marinade-history-heading">
        <h1 :aria-label="result.record.name"><slot name="record-title">{{ result.record.name }}</slot></h1>
        <p>{{ result.record.startDate }} 至 {{ result.record.endDate }} · 保存于
          <time :datetime="result.record.savedAt">{{ savedAt.format(new Date(result.record.savedAt)) }}</time>
        </p>
      </div>
      <p v-else class="marinade-record-label">
        {{ result.record.name }}<br />{{ result.record.startDate }} 至 {{ result.record.endDate }}
      </p>
      <ElButton :loading="exporting" :disabled="!report.days.length" @click="exportExcel">导出 Excel</ElButton>
    </div>
    <p v-if="!fromHistory" role="status">已保存 · 读取缓存 {{ cachedDays }} 天 · 实时获取 {{ report.days.length - cachedDays }} 天</p>
    <ElAlert v-if="exportError" :title="exportError" type="error" :closable="false" show-icon />
    <div class="marinade-result-tabs" role="tablist" aria-label="腌制消耗结果分类" @keydown="moveTabFocus">
      <button v-for="tab in tabs" :id="`${tabId}-${tab.id}-tab`" :key="tab.id" type="button" role="tab"
        :aria-selected="selectedTab === tab.id" :aria-controls="`${tabId}-${tab.id}-panel`"
        :tabindex="selectedTab === tab.id ? 0 : -1" @click="selectedTab = tab.id">{{ tab.label }}</button>
    </div>
    <div v-show="selectedTab === 'consumption'" :id="`${tabId}-consumption-panel`" class="marinade-result-panel"
      role="tabpanel" :aria-labelledby="`${tabId}-consumption-tab`">
      <section v-for="week in weeks" :key="week.start" class="marinade-week">
        <h3>{{ week.start }} 至 {{ week.end }}</h3>
        <div class="marinade-week-grid" tabindex="0">
          <table class="marinade-week-table" :aria-label="`腌制消耗 ${week.start} 至 ${week.end}`">
            <thead>
              <tr>
                <th scope="row">星期</th>
                <th v-for="column in week.columns" :key="column.date" scope="col">{{ weekdayLabel(column.date) }}</th>
              </tr>
              <tr>
                <th scope="col">{{ compact ? '半成品' : '半成品 / 单位' }}</th>
                <th v-for="column in week.columns" :key="column.date" scope="col">
                  <time :datetime="column.date">{{ compact ? column.date.slice(5).replace('-', '/') : column.date }}</time>
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(item, index) in report.items" :key="item.name">
                <th scope="row">{{ item.name }}<span class="marinade-week-unit">（{{ item.unit }}）</span></th>
                <td v-for="column in week.columns" :key="column.date">{{ column.sales?.quantities?.[index] ?? (compact ? '—' : '') }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
    <div v-show="selectedTab === 'issues'" :id="`${tabId}-issues-panel`" class="marinade-result-panel"
      role="tabpanel" :aria-labelledby="`${tabId}-issues-tab`">
      <ElAlert v-if="report.issues.length" title="相关用量可能不完整，请核对以下销售记录。" type="warning" :closable="false" show-icon />
      <div v-if="report.issues.length" class="marinade-table-wrap marinade-issues mobile-record-scroll" tabindex="0" aria-label="待核对销售表格滚动区域">
        <table class="marinade-table mobile-record-list" role="table" aria-label="待核对的销售记录">
          <thead role="rowgroup"><tr role="row"><th role="columnheader" scope="col">日期</th><th role="columnheader" scope="col">商品编码</th><th role="columnheader" scope="col">商品</th><th role="columnheader" scope="col">销量</th><th role="columnheader" scope="col">原因</th></tr></thead>
          <tbody role="rowgroup">
            <tr role="row" v-for="({ date, sale }, index) in report.issues" :key="index">
              <td role="cell" data-mobile="field" data-label="日期">{{ date }}</td>
              <td role="cell" data-mobile="field" data-label="商品编码">{{ sale.code }}</td>
              <td role="cell" data-mobile="title">{{ sale.name }}</td>
              <td role="cell" data-mobile="field" data-label="销量">{{ sale.quantity }}</td>
              <td role="cell" data-mobile="field" data-label="原因">{{ sale.reason }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="marinade-issues-empty">没有需要核对的销售记录。</p>
    </div>
    <div v-show="selectedTab === 'conversion'" :id="`${tabId}-conversion-panel`" class="marinade-result-panel"
      role="tabpanel" :aria-labelledby="`${tabId}-conversion-tab`">
      <div class="marinade-table-wrap marinade-conversion" tabindex="0" aria-label="换算表滚动区域">
        <table class="marinade-table" aria-label="腌制品换算规则">
          <thead>
            <tr><th scope="col">腌制品</th><th scope="col">每包数量</th></tr>
          </thead>
          <tbody>
            <tr v-for="item in packagedItems" :key="item.name">
              <th scope="row">{{ item.name }}</th><td>{{ item.rule }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
    <div v-show="selectedTab === 'trend'" :id="`${tabId}-trend-panel`" class="marinade-result-panel"
      role="tabpanel" :aria-labelledby="`${tabId}-trend-tab`">
      <MarinadeTrend :report="report" />
    </div>
  </div>
</template>

<style scoped src="../styles/marinade-table.css"></style>
<style scoped>
.marinade-result { display: grid; gap: 16px; min-width: 0; }
.marinade-result-heading { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px 16px; }
.marinade-history-heading { flex: 1 1 260px; min-width: 0; overflow-wrap: anywhere; }
.marinade-history-heading h1 { margin: 0; font-size: 22px; line-height: 1.6; }
.marinade-history-heading p { margin: 10px 0 0; color: #75827b; font-size: 13px; line-height: 1.8; }
.marinade-result > p, .marinade-record-label { margin: 0; color: #687d70; }
.marinade-record-label { overflow-wrap: anywhere; font-size: 14px; }
.marinade-result-tabs { display: flex; gap: 8px; overflow-x: auto; padding-bottom: 12px; border-bottom: 1px solid #e0e7df; }
.marinade-result-tabs button {
  flex-shrink: 0;
  padding: 10px 16px;
  border: 1px solid transparent;
  border-radius: 7px;
  background: transparent;
  color: #6b7d73;
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}
.marinade-result-tabs button[aria-selected='true'] { background: #eaf3ed; color: #25675a; border-color: #c7dccd; font-weight: 600; }
.marinade-result-panel { display: grid; gap: 16px; min-width: 0; }
.marinade-week { min-width: 0; }
.marinade-week h3 { margin: 0 0 8px; color: #20283e; font-size: 14px; font-weight: 700; }
.marinade-week-grid { overflow-x: auto; border: 1px solid #aebed0; }
.marinade-week-table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  color: #20283e;
  font-family: 'Microsoft YaHei', sans-serif;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.marinade-week-table :is(th, td) {
  min-width: 98px;
  height: 29px;
  padding: 4px 8px;
  border-inline-end: 1px solid #aebed0;
  border-block-end: 1px solid #aebed0;
  text-align: right;
}
.marinade-week-table th:first-child {
  position: sticky;
  inset-inline-start: 0;
  min-width: 154px;
  text-align: left;
}
.marinade-week-table thead th { background: #24374c; color: #fff; border-color: #fff; }
.marinade-week-table tbody tr {
  --name-fill: #eaf0f7;
  --first-date-fill: #fff6dc;
  --second-date-fill: #fff;
}
.marinade-week-table tbody tr:nth-child(even) {
  --name-fill: #d4e1f0;
  --first-date-fill: #ffe6ac;
  --second-date-fill: #e4edf7;
}
.marinade-week-table tbody th { background: var(--name-fill); font-weight: 400; }
.marinade-week-table tbody td:nth-child(even) { background: var(--first-date-fill); }
.marinade-week-table tbody td:nth-child(odd) { background: var(--second-date-fill); }
.marinade-week-table tr > :last-child { border-inline-end: 0; }
.marinade-week-table tbody tr:last-child > * { border-block-end: 0; }
.marinade-issues .marinade-table :is(th, td):first-child { text-align: center; }
.marinade-issues .marinade-table :is(th, td):nth-child(4),
.marinade-conversion .marinade-table :is(th, td):nth-child(2) { text-align: right; }
.marinade-issues .marinade-table td:nth-child(3), .marinade-issues .marinade-table td:last-child { white-space: normal; }
.marinade-issues-empty { margin: 0; padding: 20px 0; color: #687d70; }
@media (max-width: 760px) {
  .marinade-result { gap: 12px; }
  .marinade-result-heading > .el-button { min-height: 44px; margin-left: auto; }
  .marinade-history-heading h1 { font-size: 19px; }
  .marinade-history-heading :deep(:is(.inventory-name-edit, .inventory-rename-action, .inventory-name-input)) { min-height: 44px; }
  .marinade-history-heading :deep(:is(.inventory-name-edit, .inventory-rename-action)) { min-width: 44px; }
  .marinade-history-heading :deep(.inventory-name-input) { font-size: 16px; }
  .marinade-result-tabs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); padding-bottom: 8px; }
  .marinade-result-tabs button { min-height: 44px; padding: 6px; }
  .marinade-week h3 { font-size: 13px; }
  .marinade-week-grid { border-radius: 6px; }
  .marinade-week-table {
    table-layout: fixed;
    font-size: clamp(10px, 2.8vw, 13px);
    white-space: normal;
  }
  .marinade-week-table :is(th, td) {
    min-width: 0;
    height: 28px;
    padding: 5px 2px;
    text-align: center;
    overflow-wrap: anywhere;
  }
  .marinade-week-table th:first-child {
    position: static;
    width: 28%;
    min-width: 0;
    padding-inline: 3px;
  }
  .marinade-week-unit { white-space: nowrap; }
  .marinade-week-table thead th:has(time) { padding-inline: 0; }
  .marinade-week-table time { font-size: .9em; font-weight: 500; white-space: nowrap; }
  .marinade-conversion .marinade-table { white-space: normal; }
}
@media (max-width: 360px) {
  .marinade-week-grid { margin-inline: -8px; }
}
</style>
