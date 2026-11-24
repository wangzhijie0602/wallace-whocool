<script setup lang="ts">
import { computed, onBeforeUnmount, shallowRef } from 'vue'
import { ElTooltip } from 'element-plus'
import { editableLedgerColumns, invalidQuantity, MAX_LEDGER_REMARK_LENGTH } from '../utils/inventory-calculator'
import type { Numeric } from '../types/inventory'

const props = defineProps<{
  index: number
  material: string
  column: string
  label: string
  value?: string
  result?: Numeric
  referencePrice?: Numeric
  disabled: boolean
}>()
const emit = defineEmits<{ edit: [event: Event]; keydown: [event: KeyboardEvent]; paste: [event: ClipboardEvent] }>()

const editable = computed(() => editableLedgerColumns.some(column => column === props.column))
const isRemark = computed(() => props.column === 'remark')
const usesReferencePrice = computed(() => props.column === 'O' && !props.value && props.referencePrice != null)
const invalid = computed(() => !isRemark.value && invalidQuantity(props.value || ''))
const overflowTarget = shallowRef<HTMLInputElement>()
let overflowTimer: ReturnType<typeof setTimeout> | undefined

function hideOverflow() {
  clearTimeout(overflowTimer)
  overflowTimer = undefined
  overflowTarget.value = undefined
}

onBeforeUnmount(hideOverflow)

function edit(event: Event) {
  if (isRemark.value) {
    if ((event as InputEvent).isComposing) return
    const field = event.target as HTMLInputElement
    // 按 Unicode 字符计数，输入法确认后再截断，避免拆开表情字符。
    const text = field.value.replace(/[\u0000\r\n]/g, '')
    const characters = [...text]
    hideOverflow()
    if (characters.length > MAX_LEDGER_REMARK_LENGTH) {
      field.value = characters.slice(0, MAX_LEDGER_REMARK_LENGTH).join('')
      overflowTarget.value = field
      overflowTimer = setTimeout(hideOverflow, 2500)
    } else if (text !== field.value) {
      field.value = text
    }
  }
  emit('edit', event)
}
</script>

<template>
  <input
    v-if="editable"
    :value="usesReferencePrice ? referencePrice : value || ''"
    :title="usesReferencePrice ? '使用物料资料单价' : value || ''"
    :aria-label="`第${index + 1}行 ${material} ${label}`"
    :aria-invalid="invalid"
    :data-row="index"
    :data-column="column"
    :disabled="disabled"
    :inputmode="isRemark ? 'text' : 'decimal'"
    autocomplete="off"
    spellcheck="false"
    :maxlength="isRemark ? undefined : 32"
    @input="edit"
    @blur="hideOverflow"
    @compositionend="isRemark && edit($event)"
    @keydown="$emit('keydown', $event)"
    @paste="$emit('paste', $event)"
  />
  <span v-else :data-result="`${index}-${column}`" :class="{ 'inventory-negative': result?.startsWith('-') }">{{ result ?? '—' }}</span>
  <ElTooltip v-if="overflowTarget" :virtual-ref="overflowTarget" virtual-triggering :visible="true" :enterable="false" placement="top">
    <template #content><span role="status">备注最多填写 {{ MAX_LEDGER_REMARK_LENGTH }} 字符</span></template>
  </ElTooltip>
</template>
