<script lang="ts">
/** YYYY-MM 月份、包含起止日的 YYYY-MM-DD 日期范围，或不限制日期。 */
export type OrderDateFilter = string | [string, string] | null
</script>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElButton, ElDatePickerPanel, ElPopover, type PopoverInstance } from 'element-plus'

defineProps<{ label: string }>()
const model = defineModel<OrderDateFilter>({ required: true })
const open = ref(false)
const popover = ref<PopoverInstance>()
const mode = ref<'month' | 'range'>(Array.isArray(model.value) ? 'range' : 'month')
const month = computed(() => typeof model.value === 'string' ? model.value : undefined)
const range = computed(() => Array.isArray(model.value) ? model.value : undefined)
const text = computed(() => {
  if (range.value) return range.value.join(' 至 ')
  return month.value ? month.value.replace('-', '年') + '月' : '全部日期'
})
const calendarDefaultDate = computed(() => {
  const date = range.value?.[0] ?? (month.value ? month.value + '-01' : null)
  return date ? new Date(date + 'T00:00:00') : undefined
})

watch(mode, () => {
  // 月份和日期范围面板宽度不同，切换后重新定位，避免日历超出屏幕。
  if (open.value) void popover.value?.popperRef?.popperInstanceRef?.update()
}, { flush: 'post' })
watch(model, value => {
  if (value === null) {
    open.value = false
    mode.value = 'month'
  }
})

function apply(value: OrderDateFilter) {
  model.value = value
  open.value = false
}
</script>

<template>
  <div class="order-date-filter">
    <span>{{ label }}</span>
    <ElPopover ref="popover" v-model:visible="open" placement="bottom-start" trigger="click" role="group" width="auto"
      popper-class="store-month-popper responsive-date-range-popper" :popper-style="{ padding: '0' }"
      :popper-options="{ strategy: 'fixed' }" :persistent="false">
      <template #reference>
        <ElButton class="order-date-trigger" :aria-label="`选择${label}，${text}`" aria-haspopup="dialog"
          :aria-expanded="open">{{ text }}</ElButton>
      </template>
      <div role="dialog" :aria-label="label + '选择器'" @keydown.esc.stop="open = false">
        <div class="order-date-modes" role="group" :aria-label="label + '筛选方式'">
          <ElButton text :type="mode === 'month' ? 'primary' : 'default'" :aria-pressed="mode === 'month'"
            @click="mode = 'month'">按月</ElButton>
          <ElButton text :type="mode === 'range' ? 'primary' : 'default'" :aria-pressed="mode === 'range'"
            @click="mode = 'range'">按日</ElButton>
          <ElButton v-if="model" text class="order-date-clear" @click="apply(null)">清除日期</ElButton>
        </div>
        <ElDatePickerPanel v-if="mode === 'range'" :model-value="range" type="daterange"
          value-format="YYYY-MM-DD" :border="false" :default-value="calendarDefaultDate"
          @update:model-value="value => { if (value) apply(value) }" />
        <ElDatePickerPanel v-else :model-value="month" type="month" value-format="YYYY-MM" :border="false"
          :default-value="calendarDefaultDate" @update:model-value="apply" />
      </div>
    </ElPopover>
  </div>
</template>

<style scoped>
.order-date-filter { display:flex; flex-direction:column; gap:8px; min-width:0; font-size:13px; color:#617469; }
.order-date-trigger { width:100%; height:42px; justify-content:flex-start; }
.order-date-modes { display:flex; padding:4px 12px; border-bottom:1px solid #e4ece6; }
.order-date-modes .el-button + .el-button { margin-left:0; }
.order-date-modes .order-date-clear { margin-left:auto; }
@media (max-width: 760px) {
  .order-date-modes .el-button { min-height:44px; }
}
</style>
