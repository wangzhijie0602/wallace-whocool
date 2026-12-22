<script setup lang="ts">
import axios from 'axios'
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { ElButton, ElDialog } from 'element-plus'
import { recipeSuggestions, type RecipePreview } from '../api/recipe-suggestions'
import { errorMessage } from '../api/errors'

const props = defineProps<{ code: string }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const data = ref<RecipePreview>()
const selected = ref('')
const drafts = ref<Record<string, { include: boolean; quantity: string }>>({})
const candidate = computed(() => data.value?.candidates.find(item => item.code === selected.value))
const included = computed(() => candidate.value?.lines.filter(line => drafts.value[line.id].include) ?? [])
const reviewing = ref(false)
const saving = ref(false)
const busy = ref(false)
const stale = ref(false)
const message = ref('')
const error = ref('')
const top = ref<HTMLElement>()
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())

async function showTop() {
  await nextTick()
  top.value?.closest('.el-dialog__body')?.scrollTo({ top: 0 })
}

function failed(cause: unknown) {
  error.value = errorMessage(cause)
  stale.value = axios.isAxiosError(cause) && cause.response?.status === 409
  void showTop()
}

async function load() {
  busy.value = true
  error.value = ''
  try {
    const result = await recipeSuggestions.preview(props.code, controller.signal)
    data.value = result.data
    // 只有主动刷新成功才丢弃旧草稿，冲突时保留原差异供核对。
    drafts.value = Object.fromEntries(result.data.candidates.flatMap(item =>
      item.lines.map(line => [line.id, { include: true, quantity: line.quantity }])))
    selected.value = ''
    reviewing.value = false
    message.value = ''
    stale.value = false
  } catch (cause) {
    failed(cause)
  } finally {
    busy.value = false
  }
}
void load()

async function explain() {
  if (!data.value || busy.value || stale.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await recipeSuggestions.explain(props.code, data.value.fingerprint, controller.signal)
    message.value = result.data.analysis || result.data.notice
  } catch (cause) {
    failed(cause)
  } finally {
    busy.value = false
  }
}

function review() {
  if (!included.value.length || busy.value || stale.value) return
  if (included.value.some(line => {
    const value = drafts.value[line.id].quantity
    return !/^[0-9]+(?:[.][0-9]{1,8})?$/.test(value) || !/[1-9]/.test(value)
  })) {
    error.value = '请为每个勾选的物料填写正用量，最多 8 位小数。'
    void showTop()
    return
  }
  error.value = ''
  reviewing.value = true
  void showTop()
}

async function save() {
  if (!reviewing.value || !candidate.value || !data.value || saving.value || stale.value) return
  saving.value = true
  error.value = ''
  try {
    const lines = included.value.map(line => ({ id: line.id, quantity: drafts.value[line.id].quantity }))
    await recipeSuggestions.apply(props.code, data.value.version, candidate.value, lines)
    emit('saved')
  } catch (cause) {
    failed(cause)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <ElDialog :model-value="true" title="AI 补配方" width="680px" class="responsive-dialog management-dialog recipe-suggestions"
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving" @close="emit('close')">
    <div ref="top" class="content">
      <div v-if="error" role="alert" class="warning">
        {{ error }}
        <ElButton v-if="stale || !data" :disabled="busy" @click="load">重新匹配</ElButton>
      </div>
      <p v-if="busy" role="status">{{ data && !stale ? '正在比较参考配方…' : '正在匹配商品…' }}</p>
      <template v-if="data">
        <h3>{{ data.name }} · {{ code }}</h3>
        <p v-if="!data.candidates.length">未找到名称相近且单位、用量完整的参考商品。请在「配方」页手工新增。</p>
        <template v-else-if="!reviewing">
          <p>选择一份参考配方。百分比只表示名称相似度，请核实口味和规格。</p>
          <button v-for="item in data.candidates" :key="item.code" type="button" class="choice"
            :disabled="stale" :aria-pressed="selected === item.code" @click="selected = item.code">
            <strong>{{ item.name }}</strong><span>{{ item.similarity }}%</span>
            <small>{{ item.code }} · {{ item.lines.length }} 项物料</small>
          </button>
          <div class="explain">
            <ElButton :disabled="busy || stale" @click="explain">AI 对比参考配方</ElButton>
            <small>发送商品名称及各参考配方前 12 项摘要，最多扣 2 次额度，可能产生费用。</small>
          </div>
          <p v-if="message" class="answer">{{ message }}</p>
          <template v-if="candidate">
            <h4>勾选要新增的物料并调整用量</h4>
            <div v-for="line in candidate.lines" :key="line.id" class="row">
              <label>
                <input v-model="drafts[line.id].include" type="checkbox" :disabled="stale">
                <span>{{ line.materialName }} · {{ line.materialCode }}<small>参考 {{ line.quantity }} {{ line.unit }}</small></span>
              </label>
              <label>
                <input v-model.trim="drafts[line.id].quantity" :aria-label="line.materialName + '用量'" inputmode="decimal"
                  :disabled="!drafts[line.id].include || stale" maxlength="29">
                {{ line.unit }}
              </label>
            </div>
          </template>
        </template>
        <template v-else-if="candidate">
          <p>参考商品 · {{ candidate.name }}（{{ candidate.code }}）</p>
          <h4>变更前 · 暂无配方</h4>
          <h4>变更后 · 新增 {{ included.length }} 项</h4>
          <div v-for="line in included" :key="line.id" class="row">
            <span>{{ line.materialName }} · {{ line.materialCode }}<small>参考 {{ line.quantity }} {{ line.unit }}</small></span>
            <strong>+ {{ drafts[line.id].quantity }} {{ line.unit }}</strong>
          </div>
          <p class="warning">确认后写入共享商品库，所有门店重新计算消耗时都会使用这份配方。</p>
        </template>
      </template>
    </div>
    <template #footer>
      <ElButton :disabled="saving" @click="emit('close')">取消</ElButton>
      <ElButton v-if="reviewing" :disabled="saving" @click="reviewing = false">返回修改</ElButton>
      <ElButton v-if="reviewing" type="primary" :disabled="busy || stale" :loading="saving" @click="save">确认保存</ElButton>
      <ElButton v-else-if="data?.candidates.length" type="primary" :disabled="busy || stale || !included.length" @click="review">核对变更</ElButton>
    </template>
  </ElDialog>
</template>

<style scoped>
:global(.el-dialog.recipe-suggestions) { display: flex; flex-direction: column; max-width: calc(100vw - 16px); max-height: 84dvh; margin-top: 8dvh; }
:global(.recipe-suggestions .el-dialog__body) { overflow-y: auto; }
.content { overflow-wrap: anywhere; line-height: 1.6; color: #254635; }
h3, h4, p { margin: 6px 0 12px; }
.choice { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 4px 12px; width: 100%; cursor: pointer; margin: 8px 0; padding: 10px 12px; background: white; color: inherit; text-align: left; font: inherit; border: 1px solid #ceded6; border-radius: 10px; }
.choice[aria-pressed=true] { border-color: #167456; background: #eaf7f1; }
small { display: block; color: #536d60; font-size: 13px; }
.explain, label { display: flex; gap: 8px; align-items: center; }
.explain { margin: 14px 0; }
.row { display: grid; grid-template-columns: minmax(0, 1fr) minmax(100px, 36%); gap: 10px; align-items: center; padding: 10px 0; border-top: 1px solid #e1ebe5; }
.row strong { text-align: right; }
label { min-height: 44px; }
input[type=checkbox] { flex: none; width: 20px; height: 20px; accent-color: #126249; }
input[inputmode] { min-width: 0; width: 100%; min-height: 44px; box-sizing: border-box; padding: 0 8px; font-size: 16px; border-radius: 8px; border: 1px solid #bcd2c7; }
.answer, .warning { padding: 10px; border-radius: 8px; white-space: pre-wrap; background: #edf7f1; }
.warning { background: #fff4e4; color: #86420d; }
@media (max-width: 540px) {
  :global(.el-dialog.recipe-suggestions) { margin-top: 8px; max-height: calc(100dvh - 16px); }
  :global(.recipe-suggestions .el-dialog__footer .el-button) { flex: 1; padding-inline: 6px; min-height: 44px; }
  .explain { align-items: start; flex-direction: column; }
  .row { grid-template-columns: minmax(0, 1fr); gap: 0; }
  .row strong { text-align: left; }
}
</style>
