<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElButton, ElMessage } from 'element-plus'
import { aiSettingsApi, type AiSettings } from '../api/ai-settings'
import { errorMessage } from '../api/errors'
import AppShell from '../layouts/AppShell.vue'

const fields = [
  { key: 'dailyLimit', label: '每人每日调用次数', unit: '次', max: 2147483647, hint: '跨门店、模型共享，追问也计次。' },
  { key: 'resetMinute', label: '每日重置时间', unit: '北京时间', hint: '每天从此时开始重新计数。' },
  { key: 'userConcurrency', label: '每人并发上限', unit: '个', max: 128, hint: '每人在单个实例上可同时生成的回答数。' },
  { key: 'instanceConcurrency', label: '单实例并发上限', unit: '个', max: 128, hint: '所有用户在单个后端实例上共享，最多 128 个。' },
  { key: 'maxTokens', label: '单次最大输出', unit: 'Token', max: 8192, hint: '最多 8192 Token。设置过低可能导致回答被截断。' },
] as const
const saved = ref<AiSettings>()
const draft = ref<AiSettings>()
const busy = ref(false)
const error = ref('')
const changed = computed(() => fields.some(({ key }) => draft.value?.[key] !== saved.value?.[key]))
const invalid = computed(() => {
  const values = draft.value
  if (!values) return ''
  for (const field of fields) {
    const value = values[field.key]
    if (field.key === 'resetMinute') {
      if (!Number.isInteger(value) || value < 0 || value >= 1440) return '请选择每日重置时间。'
    } else if (!Number.isInteger(value) || value < 1 || value > field.max) {
      return field.label + '应填写 1 到 ' + field.max + ' 之间的整数。'
    }
  }
  return values.userConcurrency > values.instanceConcurrency ? '每人并发上限不能超过单实例并发上限。' : ''
})

// 直接使用北京时间的时分，避免浏览器所在时区改变配置。
const time = computed({
  get() {
    const minute = draft.value?.resetMinute
    if (minute === undefined || !Number.isInteger(minute)) return ''
    return [Math.floor(minute / 60), minute % 60].map(n => String(n).padStart(2, '0')).join(':')
  },
  set(value: string) {
    const [hours, minutes] = value.split(':').map(Number)
    if (draft.value) draft.value.resetMinute = hours * 60 + minutes
  },
})

function restore() {
  if (saved.value) draft.value = { ...saved.value }
  error.value = ''
}

async function request(update = false) {
  if (busy.value || (update && (!changed.value || invalid.value))) return
  busy.value = true
  error.value = ''
  try {
    const response = update && draft.value ? await aiSettingsApi.save(draft.value) : await aiSettingsApi.get()
    saved.value = response.data
    restore()
    if (update) ElMessage.success('设置已保存。')
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(() => request())
</script>

<template>
  <AppShell>
    <section class="settings surface" aria-labelledby="settings-title" :aria-busy="busy">
      <header>
        <h1 id="settings-title">AI 调用设置</h1>
        <p>适用于所有门店。保存后对新请求立即生效，不影响正在生成的回答。</p>
      </header>
      <form v-if="draft" novalidate @submit.prevent="request(true)">
        <div v-for="field in fields" :key="field.key" class="setting">
          <div>
            <label :for="field.key">{{ field.label }}</label>
            <p :id="field.key + '-hint'">{{ field.hint }}</p>
          </div>
          <div class="control">
            <input v-if="field.key === 'resetMinute'" :id="field.key" v-model="time" type="time"
              :disabled="busy" :aria-describedby="field.key + '-hint'" required />
            <input v-else :id="field.key" v-model.number="draft[field.key]" type="number" inputmode="numeric"
              min="1" :max="field.max" :disabled="busy" :aria-describedby="field.key + '-hint'" required />
            <span>{{ field.unit }}</span>
          </div>
        </div>
        <p v-if="draft.resetMinute !== saved?.resetMinute" class="warning">
          修改重置时间会立即切换到新时段对应的计数，可能改变当前剩余额度。历史记录不会被删除。
        </p>
        <p v-if="invalid" class="issue" role="alert">{{ invalid }}</p>
        <footer>
          <ElButton :disabled="busy || !changed" @click="restore">放弃修改</ElButton>
          <ElButton native-type="submit" type="primary" :loading="busy" :disabled="!changed || !!invalid">保存设置</ElButton>
        </footer>
      </form>
      <p v-else-if="busy" role="status">正在加载设置…</p>
      <div v-if="error" role="alert" class="issue">
        {{ error }}
        <ElButton link type="primary" :disabled="busy" @click="request()">重新加载</ElButton>
      </div>
    </section>
  </AppShell>
</template>

<style scoped>
.settings { max-width: 820px; margin: 20px auto 0; }
h1 { font-size: 26px; }
header { padding-bottom: 20px; }
p { margin: 6px 0 0; color: #59716b; font-size: 14px; line-height: 1.6; }
.setting { display: grid; grid-template-columns: 1fr 212px; gap: 16px; align-items: center; padding: 19px 0; border-top: 1px solid #e5ebe7; }
label { font-weight: 600; }
.control { display: grid; grid-template-columns: minmax(0, 1fr) 60px; align-items: center; gap: 10px; font-size: 14px; color: #59716b; }
input { width: 100%; min-width: 0; height: 44px; padding: 0 10px; border-radius: 8px; border: 1px solid #b6c8c1; color: #203c37; background: white; font-size: 16px; }
input:focus-visible { outline: 2px solid var(--el-color-primary); }
.warning { color: #905408; }
.issue { margin-top: 12px; color: #af3329; }
footer { display: flex; justify-content: flex-end; margin-top: 20px; }
.el-button { min-height: 44px; }
@media (max-width: 640px) {
  .settings { padding: 18px; }
  .setting { grid-template-columns: minmax(0, 1fr); gap: 10px; padding: 15px 0; }
  footer .el-button { flex: 1; padding-inline: 8px; }
}
</style>
