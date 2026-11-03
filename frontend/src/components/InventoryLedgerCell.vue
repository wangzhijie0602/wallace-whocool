<script setup lang="ts">
import { computed } from 'vue'
import { inputColumns, invalidQuantity } from '../utils/inventory-calculator'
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
defineEmits<{ edit: [event: Event]; keydown: [event: KeyboardEvent]; paste: [event: ClipboardEvent] }>()

const editable = computed(() => inputColumns.some((column) => column === props.column))
const usesReferencePrice = computed(() => props.column === 'O' && !props.value && props.referencePrice != null)
const invalid = computed(() => invalidQuantity(props.value || ''))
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
    inputmode="decimal"
    autocomplete="off"
    spellcheck="false"
    maxlength="32"
    @input="$emit('edit', $event)"
    @keydown="$emit('keydown', $event)"
    @paste="$emit('paste', $event)"
  />
  <span v-else :data-result="`${index}-${column}`" :class="{ 'inventory-negative': result?.startsWith('-') }">{{ result ?? '—' }}</span>
</template>
