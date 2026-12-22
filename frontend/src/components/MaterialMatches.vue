<script setup lang="ts">
import axios from 'axios'
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { ElButton, ElDialog } from 'element-plus'
import { errorMessage } from '../api/errors'
import { materialMatches, type MatchHistory, type MaterialPreview } from '../api/material-matches'

const props = defineProps<{ id: string }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const preview = ref<MaterialPreview>()
const history = ref<MatchHistory[]>([])
const choice = ref('')
const selected = computed(() => preview.value?.candidates.find(item => item.code === choice.value))
const factor = ref('')
const unit = ref('')
const reviewing = ref(false)
const busy = ref(false)
const saving = ref(false)
const stale = ref(false)
const error = ref('')
const message = ref('')
const content = ref<HTMLElement>()
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())

async function showTop() {
  await nextTick()
  content.value?.closest('.el-dialog__body')?.scrollTo({ top: 0 })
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
    if (props.id) preview.value = (await materialMatches.preview(props.id, controller.signal)).data
    else history.value = (await materialMatches.recent(controller.signal)).data
    choice.value = ''
    message.value = ''
    reviewing.value = false
    stale.value = false
  } catch (cause) {
    failed(cause)
  } finally {
    busy.value = false
  }
}
void load()

function choose(code: string) {
  // 同名不同规格不能复用上一候选的系数，也不采用草稿中自动带出的系数。
  choice.value = code
  factor.value = ''
  unit.value = selected.value?.unit ?? ''
  error.value = ''
}

async function explain() {
  if (!preview.value || busy.value || stale.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await materialMatches.explain(props.id, preview.value.fingerprint, controller.signal)
    message.value = result.data.analysis || result.data.notice
  } catch (cause) {
    failed(cause)
  } finally {
    busy.value = false
  }
}

function review() {
  if (!selected.value?.unit || stale.value || busy.value) return
  if (!/^[0-9]+(?:[.][0-9]{1,8})?$/.test(factor.value) || !/[1-9]/.test(factor.value) || !unit.value) {
    error.value = '请输入正换算系数（最多 8 位小数）和换算单位。'
  } else {
    reviewing.value = true
    error.value = ''
  }
  void showTop()
}

async function save() {
  if (!reviewing.value || !preview.value || !selected.value || saving.value || stale.value) return
  saving.value = true
  error.value = ''
  try {
    await materialMatches.confirm(props.id, preview.value.fingerprint, selected.value.code, factor.value, unit.value)
    emit('saved')
  } catch (cause) {
    reviewing.value = false
    failed(cause)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <ElDialog :model-value="true" :title="id ? '物料智能匹配' : '物料匹配记录'" width="660px"
    class="responsive-dialog management-dialog material-matches" :close-on-click-modal="false"
    :close-on-press-escape="!saving" :show-close="!saving" @close="emit('close')">
    <div ref="content" class="body">
      <div v-if="error" class="warning" role="alert">
        {{ error }}
        <ElButton v-if="!preview || stale" :disabled="busy" @click="load">重新加载</ElButton>
      </div>
      <p v-if="busy" role="status">{{ preview && !stale ? '正在解读候选…' : '正在加载…' }}</p>
      <template v-if="!id">
        <p v-if="!busy && !error">{{ history.length ? '最近 20 次确认 · 保留确认时的资料' : '暂无匹配记录' }}</p>
        <article v-for="(row, index) in history" :key="index">
          <strong>{{ row.deliveryName }}（{{ row.deliveryCode }}） → {{ row.materialName }}（{{ row.materialCode }}）</strong>
          <p>{{ row.specification || '未填规格' }} · 1 {{ row.deliveryUnit }} = {{ row.factor }} {{ row.conversionUnit }} · 标准单位 {{ row.standardUnit }}</p>
          <p>{{ row.basis }}</p>
          <small>{{ new Date(row.confirmedAt).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false }) }} · 操作人 #{{ row.actorId }}</small>
        </article>
      </template>
      <template v-else-if="preview">
        <div class="summary">
          <strong>{{ preview.draft.name }} · {{ preview.draft.code }}</strong>
          <p>{{ preview.draft.specification || '规格未知' }} · 配送单位 {{ preview.draft.unit }}</p>
          <small v-if="preview.draft.conversionUnit">草稿换算单位 {{ preview.draft.conversionUnit }}</small>
        </div>
        <p v-if="!preview.candidates.length">暂无可靠候选。请关闭窗口，通过「补充资料」搜索或新增物料。</p>
        <template v-else-if="!reviewing">
          <p v-if="preview.candidates.length > 1" class="warning">存在多个候选，请对照规格和单位选择一项。</p>
          <p v-else>请核对候选后手动选择。若不合适，请通过「补充资料」处理。</p>
          <div class="explain">
            <ElButton :disabled="busy || stale" @click="explain">AI 解读候选</ElButton>
            <small>发送配送名称、规格、单位和前 8 项候选摘要，最多扣 2 次额度，可能产生费用。</small>
          </div>
          <p v-if="message" class="summary">{{ message }}</p>
          <article v-for="item in preview.candidates" :key="item.code" :class="{ chosen: choice === item.code }">
            <label class="choice">
              <input type="radio" name="material-choice" :checked="choice === item.code" :disabled="!item.unit || stale"
                @change="choose(item.code)">
              <strong>{{ item.name }}（{{ item.code }}） · {{ item.unit || '缺标准单位' }}</strong>
            </label>
            <p>{{ item.reasons.join(' · ') }}</p>
            <p v-for="warning in item.warnings" :key="warning" class="risk">{{ warning }}</p>
            <details v-if="item.references.length">
              <summary>参考配送规格（{{ item.references.length }}）</summary>
              <p v-for="reference in item.references" :key="reference">{{ reference }}</p>
            </details>
            <div v-if="choice === item.code" class="inputs">
              <strong>每 1 {{ preview.draft.unit }}折合多少物料？</strong>
              <label>换算系数<input v-model.trim="factor" :disabled="stale" inputmode="decimal" maxlength="29" placeholder="请填写"></label>
              <label>换算单位<input v-model.trim="unit" :disabled="stale" maxlength="100"></label>
            </div>
          </article>
        </template>
        <template v-else-if="selected">
          <h3>新增配送规格</h3>
          <p>{{ selected.name }}（{{ selected.code }}） · 标准单位 {{ selected.unit }}</p>
          <strong>1 {{ preview.draft.unit }} = {{ factor }} {{ unit }}</strong>
          <p>{{ selected.reasons.join(' · ') }}</p>
          <p v-for="warning in selected.warnings" :key="warning" class="risk">{{ warning }}</p>
          <p class="warning">确认后写入共享配送资料并移除待完善项。请核对包装和换算数量，已有规格保持不变。</p>
        </template>
      </template>
    </div>
    <template #footer>
      <ElButton :disabled="saving" @click="emit('close')">{{ id ? '取消' : '关闭' }}</ElButton>
      <ElButton v-if="reviewing" :disabled="saving" @click="reviewing = false">返回修改</ElButton>
      <ElButton v-if="reviewing" type="primary" :loading="saving" @click="save">确认匹配</ElButton>
      <ElButton v-else-if="preview?.candidates.length" type="primary" :disabled="!selected || stale || busy" @click="review">核对匹配</ElButton>
    </template>
  </ElDialog>
</template>

<style scoped>
:global(.el-dialog.material-matches) { display: flex; flex-direction: column; max-width: calc(100vw - 16px); max-height: 84dvh; margin-top: 8dvh; }
:global(.material-matches .el-dialog__body) { overflow-y: auto; }
.body { overflow-wrap: anywhere; line-height: 1.6; color: #254635; }
strong { font-size: 15px; }
article { border: 1px solid #d5e4db; padding: 10px 14px; border-radius: 12px; margin: 10px 0; }
article.chosen { border-color: #167456; background: #f7fcf9; }
p { margin: 5px 0; }
.summary, .warning { padding: 10px 12px; background: #ecf6ef; border-radius: 10px; white-space: pre-wrap; }
.warning { background: #fff3df; margin: 10px 0; }
.warning, .risk { color: #884710; }
small { color: #536d60; font-size: 13px; }
.explain, .choice { display: flex; align-items: center; gap: 10px; }
.explain { margin: 12px 0; }
.choice, summary { cursor: pointer; min-height: 44px; }
summary { line-height: 44px; color: #126249; }
input[type=radio] { width: 20px; height: 20px; flex: none; accent-color: #126249; }
.inputs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin: 10px 0; }
.inputs strong { grid-column: 1 / -1; }
.inputs input { box-sizing: border-box; width: 100%; min-height: 44px; border: 1px solid #bcd2c7; border-radius: 8px; padding: 0 8px; font-size: 16px; }
@media (max-width: 540px) {
  :global(.el-dialog.material-matches) { margin-top: 8px; max-height: calc(100dvh - 16px); }
  :global(.material-matches .el-dialog__footer .el-button) { flex: 1; padding-inline: 6px; min-height: 44px; }
  .explain { flex-direction: column; align-items: start; }
}
</style>
