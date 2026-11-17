<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElSegmented } from 'element-plus'
import type { MarinadeReport } from '../api/marinade'

const props = defineProps<{ report: MarinadeReport }>()
const selectedName = ref('')
const dayRange = ref('all')
const dayOptions = [
  { label: '全部', value: 'all' },
  { label: '周一到周四', value: 'mon-thu' },
  { label: '仅五六日', value: 'fri-sun' },
]
const inspectedIndex = ref<number>()
const frame = ref<HTMLDivElement>()
const frameWidth = ref(800)
const height = 340
const left = 60
const top = 48
const bottom = 306
const tickFormat = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 1 })
const valueFormat = new Intl.NumberFormat('zh-CN', { minimumFractionDigits: 1, maximumFractionDigits: 1 })

watch(() => props.report.items, items => {
  selectedName.value = items.find(item => item.name === '辣肉')?.name ?? items[0]?.name ?? ''
  inspectedIndex.value = undefined
}, { immediate: true })

const selectedIndex = computed(() => props.report.items.findIndex(item => item.name === selectedName.value))
const unit = computed(() => props.report.items[selectedIndex.value]?.unit ?? '')
const series = computed(() => props.report.days.map(day => {
  const quantity = day.quantities?.[selectedIndex.value]
  const value = quantity == null ? NaN : Number(quantity)
  return { date: day.date, weekday: new Date(day.date).getUTCDay(), value: Number.isFinite(value) ? value : null }
}).filter(({ weekday }) => {
  const isMondayToThursday = weekday >= 1 && weekday <= 4
  return dayRange.value === 'all' || (dayRange.value === 'mon-thu' ? isMondayToThursday : !isMondayToThursday)
}))

function resetDayInspection() {
  inspectedIndex.value = undefined
  if (frame.value) frame.value.scrollLeft = 0
}

const plot = computed(() => {
  const values = series.value.flatMap(point => point.value == null ? [] : [point.value])
  if (!values.length) return null

  const min = Math.min(...values)
  const max = Math.max(...values)
  const span = max - min
  const padding = span > 0 ? Math.max(0.05, span * 0.04) : Math.max(0.2, Math.abs(min) * 0.04)
  const lower = min >= 0 ? Math.max(0, min - padding) : min - padding
  const upper = max <= 0 && min < 0 ? Math.min(0, max + padding) : max + padding
  const desiredStep = Math.max(0.1, (upper - lower) / 8)
  const magnitude = 10 ** Math.floor(Math.log10(desiredStep))
  const step = ([1, 2, 5].find(factor => factor * magnitude >= desiredStep) ?? 10) * magnitude
  const low = Math.floor(lower / step)
  const high = Math.max(low + 1, Math.ceil(upper / step))
  const y = (value: number) => bottom - (value / step - low) / (high - low) * (bottom - top)
  const last = series.value.length - 1
  const pointSpacing = Math.max(48, ...values.map(value => valueFormat.format(value).length * 8 + 12))
  const right = pointSpacing / 2
  const width = Math.max(frameWidth.value, left + last * pointSpacing + right)
  const plotWidth = width - left - right
  const points = series.value.map((point, index) => ({
    ...point,
    x: left + plotWidth * (last ? index / last : 0.5),
    y: point.value == null ? null : y(point.value),
  }))
  const path = points.map((point, index) => point.y == null ? ''
    : `${points[index - 1]?.y == null ? 'M' : 'L'}${point.x},${point.y}`).join(' ')
  const ticks = Array.from({ length: (high - low) * 2 + 1 }, (_, index) => {
    const value = (low + index / 2) * step
    return { value, y: y(value), minor: index % 2 === 1 }
  })
  return { points, path, ticks, width, plotWidth }
})

const activeIndex = computed(() => inspectedIndex.value ?? series.value.findLastIndex(point => point.value != null))
const activePoint = computed(() => plot.value?.points[activeIndex.value])

function inspectPointer(event: PointerEvent) {
  if (!plot.value) return
  const bounds = (event.currentTarget as SVGElement).getBoundingClientRect()
  const position = (event.clientX - bounds.left) / bounds.width * plot.value.width
  const fraction = (position - left) / plot.value.plotWidth
  inspectedIndex.value = Math.round(Math.max(0, Math.min(1, fraction)) * (series.value.length - 1))
}

function inspectNeighbor(offset: number) {
  inspectedIndex.value = Math.max(0, Math.min(series.value.length - 1, activeIndex.value + offset))
  if (!frame.value || !activePoint.value) return
  const x = activePoint.value.x
  if (x < frame.value.scrollLeft + 24 || x > frame.value.scrollLeft + frame.value.clientWidth - 24) {
    frame.value.scrollLeft = x - frame.value.clientWidth / 2
  }
}

let observer: ResizeObserver | undefined
onMounted(() => {
  observer = new ResizeObserver(([entry]) => {
    if (entry?.contentRect.width) frameWidth.value = Math.max(200, entry.contentRect.width)
  })
  if (frame.value) observer.observe(frame.value)
})
onBeforeUnmount(() => observer?.disconnect())
</script>

<template>
  <div class="marinade-trend">
    <div class="trend-toolbar">
      <select v-model="selectedName" aria-label="腌制品" :disabled="!report.items.length" @change="inspectedIndex = undefined">
        <option v-for="item in report.items" :key="item.name" :value="item.name">{{ item.name }}（{{ item.unit }}）</option>
      </select>
      <ElSegmented v-model="dayRange" :options="dayOptions" class="trend-day-filter" aria-label="星期筛选" @change="resetDayInspection" />
      <p v-if="activePoint" class="sr-only" role="status">
        <time :datetime="activePoint.date">{{ activePoint.date }}</time>
        <strong>{{ activePoint.value == null ? '无数据' : `${valueFormat.format(activePoint.value)} ${unit}` }}</strong>
      </p>
    </div>
    <div ref="frame" class="trend-frame">
      <svg v-if="plot" :viewBox="`0 0 ${plot.width} ${height}`" :width="plot.width" :height="height" role="img" tabindex="0"
        :aria-label="`${selectedName}每日消耗折线图（${unit}），按左右方向键查看每日数值`"
        @pointermove="inspectPointer" @pointerdown="inspectPointer" @keydown.left.prevent="inspectNeighbor(-1)" @keydown.right.prevent="inspectNeighbor(1)">
        <text :x="left" y="21">消耗量（{{ unit }}）</text>
        <g v-for="tick in plot.ticks" :key="tick.value">
          <line :x1="left" :x2="left + plot.plotWidth" :y1="tick.y" :y2="tick.y"
            :class="{ 'zero-line': tick.value === 0, 'minor-line': tick.minor }" />
          <text v-if="!tick.minor" :x="left - 10" :y="tick.y" text-anchor="end" dominant-baseline="middle">{{ tickFormat.format(tick.value) }}</text>
        </g>
        <text v-for="point in plot.points" :key="point.date" :x="point.x" :y="height - 13" text-anchor="middle" class="date-tick"
          :class="{ 'friday-date': point.weekday === 5, 'weekend-date': point.weekday === 6 || point.weekday === 0 }">{{ point.date.slice(5) }}</text>
        <line v-if="activePoint" :x1="activePoint.x" :x2="activePoint.x" :y1="top" :y2="bottom" class="active-guide" />
        <path :d="plot.path" />
        <template v-for="point in plot.points" :key="point.date">
          <g v-if="point.y != null && point.value != null">
            <circle :cx="point.x" :cy="point.y" :r="point.date === activePoint?.date ? 5 : 3" />
            <text :x="point.x" :y="point.y - 10" class="point-value" text-anchor="middle">{{ valueFormat.format(point.value) }}</text>
          </g>
        </template>
      </svg>
      <p v-else class="trend-empty">当前筛选下没有消耗数据。</p>
    </div>
  </div>
</template>

<style scoped>
.marinade-trend { min-width: 0; display: grid; gap: 12px; }
.trend-toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 16px; }
.trend-day-filter { margin-inline-start: auto; max-width: 100%; }
.trend-toolbar select { max-width: 100%; min-height: 36px; padding: 4px 10px; border: 1px solid #cfdad3; border-radius: 6px; background: #fff; color: inherit; font: inherit; font-size: 14px; }
.trend-frame { min-width: 0; overflow-x: auto; border: 1px solid #e0e7df; border-radius: 8px; }
.trend-frame svg { display: block; }
.trend-frame svg:focus-visible { outline-offset: -2px; }
.trend-frame text { fill: #586d61; font-size: 12px; }
.trend-frame .friday-date { fill: #946200; font-weight: 600; }
.trend-frame .weekend-date { fill: #b8323a; font-weight: 600; }
.trend-frame line { stroke: #e0e7df; }
.trend-frame .zero-line { stroke: #9caf9f; }
.trend-frame .minor-line { stroke: #d7e1da; stroke-dasharray: 4 4; }
.trend-frame .active-guide { stroke: #83a597; stroke-dasharray: 4 4; }
.trend-frame path { fill: none; stroke: #25675a; stroke-width: 2.5; stroke-linecap: round; stroke-linejoin: round; }
.trend-frame circle { fill: #25675a; stroke: #fff; stroke-width: 1.5; }
.trend-frame .point-value { fill: #25675a; stroke: #fff; stroke-width: 3px; paint-order: stroke; font-weight: 600; }
.trend-empty { margin: 0; padding: 36px 16px; text-align: center; color: #687d70; }
@media (max-width: 760px) {
  .trend-toolbar { display: grid; grid-template-columns: minmax(0, 1fr); }
  .trend-toolbar select { width: 100%; min-height: 44px; font-size: 16px; }
  .trend-day-filter { width: 100%; min-height: 44px; margin-inline-start: 0; }
  .trend-day-filter :deep(.el-segmented__item) { padding-inline: 4px; }
}
</style>
