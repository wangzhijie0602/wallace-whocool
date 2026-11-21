<script setup lang="ts" generic="RecordType extends { id: string | number; name: string; version: number }">
import { nextTick, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { errorMessage } from '../api/errors'

const props = withDefaults(defineProps<{
  record: RecordType
  rename: (id: RecordType['id'], version: number, name: string) => Promise<{ data: RecordType }>
  label?: string
  disabled?: boolean
}>(), { label: '销售' })
const emit = defineEmits<{ renamed: [record: RecordType] }>()
const nameMaxLength = 120
const visible = ref(false)
const name = ref('')
const busy = ref(false)
const error = ref('')
const input = ref<HTMLInputElement | null>(null)
const originalRecord = shallowRef<Pick<RecordType, 'id' | 'version'>>()

async function open() {
  const { id, name: recordName, version } = props.record
  // 保存时使用打开编辑器时的标识和版本，后台刷新不能绕过并发检查。
  originalRecord.value = { id, version }
  name.value = recordName
  error.value = ''
  visible.value = true
  await nextTick()
  input.value?.focus()
  input.value?.select()
}
function resetEditor() {
  originalRecord.value = undefined
  visible.value = false
  error.value = ''
}

function cancel() {
  if (!busy.value) resetEditor()
}

// 独立详情页切换记录时，关闭旧记录的编辑器并忽略迟到的保存结果。
watch(() => props.record.id, resetEditor)
async function save() {
  const editing = originalRecord.value
  if (busy.value || props.disabled || !editing) return
  if (editing.id !== props.record.id) {
    cancel()
    return
  }

  const value = name.value.trim()
  if (!value || value.length > nameMaxLength || /[\x00-\x1f\x7f]/.test(value)) {
    error.value = `请输入 1–${nameMaxLength} 个字符的${props.label}名称，不能包含换行等控制字符。`
    return
  }
  if (value === props.record.name) {
    cancel()
    return
  }

  busy.value = true
  error.value = ''
  try {
    const { data } = await props.rename(editing.id, editing.version, value)
    if (editing !== originalRecord.value || editing.id !== props.record.id) return
    emit('renamed', data)
    resetEditor()
    ElMessage.success(`${props.label}名称已更新`)
  } catch (cause) {
    if (editing === originalRecord.value && editing.id === props.record.id) {
      error.value = errorMessage(cause)
    }
  } finally {
    busy.value = false
  }
}

function handleEditorKey(event: KeyboardEvent) {
  // 输入法合成期间，回车和 Esc 由输入法用于确认或取消候选词。
  if (event.isComposing) return
  event.preventDefault()
  if (event.key === 'Enter') void save()
  else cancel()
}
</script>

<template>
  <span v-if="visible" class="inventory-inline-rename" role="group" :aria-label="label + '名称编辑'">
    <span class="inventory-inline-rename-controls">
      <input
        ref="input"
        v-model="name"
        class="inventory-name-input"
        :aria-label="label + '名称'"
        :maxlength="nameMaxLength"
        :disabled="busy || disabled"
        :aria-invalid="!!error"
        @input="error = ''"
        @keydown.enter="handleEditorKey"
        @keydown.esc="handleEditorKey"
      />
      <button type="button" class="inventory-rename-action inventory-rename-cancel" aria-label="取消重命名" title="取消重命名" :disabled="busy" @click="cancel">
        <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18" /></svg>
      </button>
      <button type="button" class="inventory-rename-action inventory-rename-save" aria-label="保存名称" :title="busy ? '正在保存…' : '保存名称'" :disabled="busy || disabled" @click="save">
        <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m5 12 4 4L19 6" /></svg>
      </button>
    </span>
    <span v-if="error" role="alert" class="inventory-rename-error">{{ error }}</span>
  </span>
  <span v-else class="inventory-name-with-edit">
    <span>{{ record.name }}</span>
    <button type="button" class="inventory-name-edit" :aria-label="'重命名' + label + ' ' + record.name" :title="'重命名' + label" :disabled="busy || disabled" @click="open">
      <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m15 5 4 4M4 20l4-1 12-12a2.8 2.8 0 0 0-4-4L4 15l-1 6Z" /></svg>
    </button>
  </span>
</template>
