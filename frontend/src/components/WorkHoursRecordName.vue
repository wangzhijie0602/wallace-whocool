<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { workHoursApi, type WorkHoursRecord } from '../api/work-hours'
import { errorMessage } from '../api/errors'
import { notifyWorkHoursChanged } from '../utils/work-hours-events'

const props = defineProps<{ record: WorkHoursRecord; disabled?: boolean }>()
const emit = defineEmits<{ renamed: [record: WorkHoursRecord] }>()
const visible = ref(false), name = ref(''), busy = ref(false), error = ref(''), version = ref(0)
const input = ref<HTMLInputElement | null>(null)
async function open() {
  name.value = props.record.name; version.value = props.record.version; error.value = ''; visible.value = true
  await nextTick(); input.value?.focus(); input.value?.select()
}
function cancel() { if (!busy.value) { visible.value = false; error.value = '' } }
async function save() {
  if (busy.value || props.disabled) return
  const value = name.value.trim()
  if (!value || value.length > 120 || /[\x00-\x1f\x7f]/.test(value)) {
    error.value = '请输入 1–120 个字符的工时名称，不能包含换行等控制字符。'; return
  }
  if (value === props.record.name) { visible.value = false; return }
  busy.value = true; error.value = ''
  try {
    const { data } = await workHoursApi.rename(props.record.id, version.value, value)
    emit('renamed', data); visible.value = false; notifyWorkHoursChanged(); ElMessage.success('工时名称已更新')
  } catch (cause) { error.value = errorMessage(cause) }
  finally { busy.value = false }
}
</script>

<template>
  <span v-if="visible" class="inventory-inline-rename" role="group" aria-label="工时名称编辑">
    <span class="inventory-inline-rename-controls">
      <input ref="input" v-model="name" class="inventory-name-input" aria-label="工时名称" maxlength="120" :disabled="busy || disabled" :aria-invalid="!!error" @input="error = ''" @keydown.enter.prevent="save" @keydown.esc.prevent="cancel" />
      <button type="button" class="inventory-rename-action inventory-rename-cancel" aria-label="取消重命名" :disabled="busy" @click="cancel">×</button>
      <button type="button" class="inventory-rename-action inventory-rename-save" aria-label="保存名称" :disabled="busy || disabled" @click="save">✓</button>
    </span>
    <span v-if="error" role="alert" class="inventory-rename-error">{{ error }}</span>
  </span>
  <span v-else class="inventory-name-with-edit">
    <span>{{ record.name }}</span>
    <button type="button" class="inventory-name-edit" :aria-label="'重命名工时 ' + record.name" title="重命名工时" :disabled="disabled" @click="open">
      <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m15 5 4 4M4 20l4-1 12-12a2.8 2.8 0 0 0-4-4L4 15l-1 6Z" /></svg>
    </button>
  </span>
</template>
