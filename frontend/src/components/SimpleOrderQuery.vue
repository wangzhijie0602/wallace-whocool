<script setup lang="ts">
import { computed } from 'vue'
import { ElButton } from 'element-plus'
import OrderDateFilter, { type OrderDateFilter as DateFilter } from './CalendarDatePicker.vue'
import { resolveOrderDateRange, type OrderDateRange } from '../utils/order-date-query'

defineProps<{ label: string; loading?: boolean; maxRangeDays?: number }>()
const model = defineModel<DateFilter>({ required: true })
const emit = defineEmits<{ confirm: [range: OrderDateRange] }>()
const range = computed(() => resolveOrderDateRange(model.value))
</script>

<template>
  <form class="simple-order-query" @submit.prevent="range && !loading && emit('confirm', range)">
    <OrderDateFilter v-model="model" :label="label" required-date :max-range-days="maxRangeDays" />
    <div class="simple-order-actions">
      <ElButton native-type="submit" type="primary" :disabled="!range" :loading="loading">确定</ElButton>
      <slot name="secondary-action" />
    </div>
  </form>
</template>

<style scoped>
.simple-order-query { display: flex; align-items: flex-end; flex-wrap: wrap; gap: 12px; }
.simple-order-query .order-date-filter { flex: 1 1 225px; max-width: 320px; }
.simple-order-actions { display: flex; align-items: center; justify-content: space-between; flex: 1; gap: 12px; }
.simple-order-actions :deep(.el-button) { min-height: 42px; margin-inline-start: 0; }
@media (max-width: 760px) {
  .simple-order-query { align-items: stretch; flex-direction: column; }
  .simple-order-query .order-date-filter { flex: none; max-width: none; }
  .simple-order-actions :deep(.el-button) { min-height: 44px; }
  .simple-order-actions > .el-button:only-child { width: 100%; }
}
</style>
