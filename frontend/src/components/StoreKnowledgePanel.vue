<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { errorMessage } from '../api/errors'
import { knowledgeApi, type KnowledgeDocument, type KnowledgeDraft, type KnowledgeResult } from '../api/store-knowledge'

const props = defineProps<{ accountId: number }>()
const mode = ref<'search' | 'list' | 'edit'>('search')
const documents = shallowRef<KnowledgeDocument[]>([])
const current = shallowRef<KnowledgeDocument>()
const draft = ref<KnowledgeDraft>({ title: '', source: '', content: '', expiresOn: null })
const deleting = ref('')
const question = ref('')
const result = shallowRef<KnowledgeResult>()
// 保留检索序号与出处对应关系，同时把选中的答案置顶，避免在手机上翻找。
const citations = computed(() => {
  const data = result.value
  if (!data) return []
  return data.citations.map((item, index) => ({ ...item, rank: index + 1, chosen: data.answer === index + 1 }))
    .sort((a, b) => Number(b.chosen) - Number(a.chosen))
})
const error = ref('')
const busy = ref(false)
const controller = new AbortController()
const { signal } = controller
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
onBeforeUnmount(() => controller.abort())
watch(question, () => { result.value = undefined; error.value = '' })

async function run(task: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  result.value = undefined
  try {
    await task()
  } catch (cause) {
    if (!signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

async function refresh() {
  mode.value = 'list'
  deleting.value = ''
  documents.value = []
  documents.value = (await knowledgeApi.list(props.accountId, signal)).data
}

function edit(doc?: KnowledgeDocument) {
  current.value = doc
  draft.value = { title: doc?.title ?? '', source: doc?.source ?? '', content: doc?.content ?? '', expiresOn: doc?.expiresOn ?? null }
  mode.value = 'edit'
  error.value = ''
  deleting.value = ''
}

function save() {
  return run(async () => {
    const body = { ...draft.value, expiresOn: draft.value.expiresOn || null }
    if (current.value) await knowledgeApi.update(props.accountId, current.value, body, signal)
    else await knowledgeApi.create(props.accountId, body, signal)
    await refresh()
  })
}

function remove(doc: KnowledgeDocument) {
  return run(async () => {
    await knowledgeApi.remove(props.accountId, doc, signal)
    await refresh()
  })
}

function search(fingerprint?: string) {
  return run(async () => {
    result.value = (await knowledgeApi.query(props.accountId, question.value, fingerprint, signal)).data
  })
}
</script>

<template>
  <section class="knowledge" aria-label="本店知识库" :aria-busy="busy">
    <div v-if="mode !== 'edit'" class="tabs">
      <button :aria-pressed="mode === 'search'" :disabled="busy" @click="mode = 'search'; error = ''">查找答案</button>
      <button :aria-pressed="mode === 'list'" :disabled="busy" @click="run(refresh)">管理文档</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">处理中…</p>
    <form v-if="mode === 'edit'" @submit.prevent="save">
      <strong>{{ current ? '修订文档 · V' + current.version : '新增文档' }}</strong>
      <p>只保存本店可用的资料，请勿录入个人信息、密钥或敏感单据。修订后替换原文。</p>
      <label>标题<input v-model="draft.title" required maxlength="100" placeholder="例如，交接班流程"></label>
      <label>出处<input v-model="draft.source" required maxlength="200" placeholder="例如，值班手册第 3 页"></label>
      <label>有效期至（可留空）<input v-model="draft.expiresOn" type="date"></label>
      <label>正文<textarea v-model="draft.content" required rows="6" maxlength="12000" placeholder="按条分行，便于检索和引用"></textarea></label>
      <p>{{ draft.content.length }} / 12000</p>
      <div class="actions">
        <button type="button" :disabled="busy" @click="run(refresh)">取消</button>
        <button class="primary" :disabled="busy || !draft.title.trim() || !draft.source.trim() || !draft.content.trim()">保存文档</button>
      </div>
    </form>
    <template v-else-if="mode === 'list'">
      <div class="actions">
        <button class="primary" :disabled="busy || documents.length >= 100" @click="edit()">新增文档</button>
        <button :disabled="busy" @click="run(refresh)">刷新列表</button>
      </div>
      <p v-if="!documents.length && !busy && !error">本店暂无文档，添加资料后即可检索。</p>
      <article v-for="doc in documents" :key="doc.id">
        <strong>{{ doc.title }} · V{{ doc.version }}</strong>
        <p>{{ doc.source }} · {{ doc.expiresOn ? (doc.expiresOn < today ? '已过期 ' : '有效至 ') + doc.expiresOn : '长期有效' }}</p>
        <details><summary>查看正文</summary><div class="content">{{ doc.content }}</div></details>
        <div v-if="deleting === doc.id" class="actions">
          <p>删除后无法恢复，确定删除这份文档吗？</p>
          <button :disabled="busy" @click="deleting = ''">取消删除</button>
          <button class="danger" :disabled="busy" @click="remove(doc)">确认删除</button>
        </div>
        <div v-else class="actions">
          <button :disabled="busy" @click="edit(doc)">编辑</button>
          <button class="danger" :disabled="busy" @click="deleting = doc.id">删除</button>
        </div>
      </article>
    </template>
    <template v-else>
      <form @submit.prevent="search()">
        <label>问题或关键词<input v-model="question" required minlength="2" maxlength="200" :disabled="busy" placeholder="例如，交接班要做什么？"></label>
        <p>只检索本店有效文档，不消耗额度。首次使用请先添加文档。</p>
        <button class="primary" :disabled="busy || question.trim().length < 2">检索原文</button>
      </form>
      <template v-if="result">
        <p v-if="result.notice" role="status">{{ result.notice }}</p>
        <template v-if="result.fingerprint && !result.answer">
          <p>请先核对下方片段。点击后将问题与候选原文发送至 DeepSeek，消耗 AI 额度。</p>
          <button :disabled="busy" @click="search(result.fingerprint)">AI 选取答案</button>
        </template>
        <article v-for="c in citations" :key="c.id + '/' + c.line" :class="{ answer: c.chosen }">
          <strong>{{ c.chosen ? 'AI 选中的原文答案' : '候选原文 ' + c.rank }}</strong>
          <div class="content">{{ c.excerpt }}</div>
          <p>{{ c.title }} · V{{ c.version }} · 第 {{ c.line }} 行</p>
          <p>出处 · {{ c.source }}{{ c.expiresOn ? ' · 有效至 ' + c.expiresOn : '' }}</p>
        </article>
      </template>
    </template>
  </section>
</template>

<style scoped>
.knowledge { flex: 1; min-height: 0; overflow: auto; padding: 14px 20px 28px; color: #274e40; overflow-wrap: anywhere; }
.tabs, .actions { display: flex; gap: 8px; flex-wrap: wrap; margin: 6px 0 12px; }
.tabs button { flex: 1; }
button, input, textarea { box-sizing: border-box; min-height: 44px; font: inherit; padding: 6px 10px; border: 1px solid #bed4ca; background: white; border-radius: 8px; color: #145c48; }
button, summary { cursor: pointer; }
button:disabled { cursor: default; opacity: .6; }
.primary, [aria-pressed=true] { background: #11614d; color: white; }
label { display: block; margin-top: 10px; }
input, textarea { display: block; width: 100%; min-width: 0; margin-top: 4px; color: #223e33; }
textarea { resize: vertical; }
p { margin: 8px 0; color: #50675e; }
article { margin-top: 14px; padding: 12px; background: #f1f6f4; border-radius: 10px; }
.answer { border: 2px solid #11614d; background: #e6f7ef; }
.content { white-space: pre-wrap; margin-top: 6px; }
summary { line-height: 44px; }
.danger, [role=alert] { color: #a13722; }
@media (max-height: 600px) { .knowledge { min-height: 360px; } }
@media (max-width: 480px) { .knowledge { padding: 10px 14px 24px; } input, textarea { font-size: 16px; } }
</style>
