<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElSelect,
  ElOption,
  ElDialog,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElPagination,
  ElTooltip,
} from 'element-plus'
import { manyibaoApi, type ManyibaoAccount } from '../api/manyibao'
import chinaRegions from '../../../shared/china-regions.json'
import { errorMessage } from '../api/errors'
import { useManyibaoStore } from '../stores/manyibao'

const props = defineProps<{ embedded?: boolean }>()
const stores = useManyibaoStore()
const emit = defineEmits<{ changed: []; busy: [value: boolean] }>()
const accounts = ref<ManyibaoAccount[]>([])
const total = ref(0)
const page = ref(1)
const query = ref('')
const appliedQuery = ref('')
const loading = ref(false)
const busy = ref(false)
watch(busy, value => emit('busy', value), { flush: 'sync' })
const error = ref('')
const formError = ref('')
const editing = ref(false)
const editId = ref<number | null>(null)
const form = reactive({ username: '', password: '', remark: '', region: '' })
const validationField = ref<'username' | 'password' | 'region' | ''>('')
const accountInput = ref<HTMLInputElement>()
const passwordInput = ref<HTMLInputElement>()
const regionSelect = ref<InstanceType<typeof ElSelect>>()
const usernameInvalid = computed(() => validationField.value === 'username' && !form.username.trim())
const passwordInvalid = computed(() => validationField.value === 'password' && editId.value === null && !form.password)
const regionInvalid = computed(() => validationField.value === 'region' && !form.region)
const regionOptions = chinaRegions.flatMap(province => [
  ...(province.children.some(city => city.name === province.name) ? [] : [{ value: province.code, label: province.name }]),
  ...province.children.map(city => ({ value: `${province.code}/${city.code}`, label: city.name })),
])
const showInputPassword = ref(false)
const secretDialog = ref(false)
const secretName = ref('')
const secret = ref('')
const secretLoading = ref(false)
const secretError = ref('')
const passwordVisibleMs = 30_000
let secretRequest: AbortController | undefined
let listRequest: AbortController | undefined
let secretTimer: ReturnType<typeof setTimeout> | undefined

async function load() {
  listRequest?.abort()
  const request = new AbortController()
  listRequest = request
  const { signal } = request
  loading.value = true
  error.value = ''
  try {
    const { data } = await manyibaoApi.list(page.value, appliedQuery.value, signal)
    if (signal.aborted) return
    accounts.value = data.items
    total.value = data.total
  } catch (cause) {
    if (!signal.aborted) {
      accounts.value = []
      error.value = errorMessage(cause)
    }
  } finally {
    if (listRequest === request) {
      listRequest = undefined
      loading.value = false
    }
  }
}

function search() {
  page.value = 1
  appliedQuery.value = query.value.trim()
  void load()
}

function openEditor(account?: ManyibaoAccount) {
  validationField.value = ''
  editId.value = account?.id ?? null
  form.username = account?.username ?? ''
  form.password = ''
  form.remark = account?.remark ?? ''
  form.region = account?.provinceCode ? [account.provinceCode, account.cityCode].filter(Boolean).join('/') : ''
  formError.value = ''
  showInputPassword.value = false
  editing.value = true
}

function clearForm() {
  validationField.value = ''
  form.username = ''
  form.password = ''
  form.remark = ''
  form.region = ''
  showInputPassword.value = false
}

async function save() {
  if (busy.value) return
  formError.value = ''
  validationField.value = !form.username.trim() ? 'username' : editId.value === null && !form.password ? 'password' : !form.region ? 'region' : ''
  if (validationField.value) {
    if (validationField.value === 'username') accountInput.value?.focus()
    else if (validationField.value === 'password') passwordInput.value?.focus()
    else regionSelect.value?.focus()
    return
  }
  busy.value = true
  try {
    const [provinceCode = '', cityCode = ''] = form.region.split('/')
    const body = {
      username: form.username.trim(),
      password: form.password,
      remark: form.remark,
      provinceCode,
      cityCode,
    }
    if (editId.value === null) await manyibaoApi.create(body)
    else await manyibaoApi.update(editId.value, body)
    editing.value = false
    clearForm()
    ElMessage.success('满意堡账号已保存')
    page.value = 1
    query.value = ''
    appliedQuery.value = ''
    await load()
    await stores.refresh()
    emit('changed')
  } catch (cause) {
    formError.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

function clearSecret() {
  secretRequest?.abort()
  secretRequest = undefined
  clearTimeout(secretTimer)
  secretTimer = undefined
  secret.value = ''
  secretName.value = ''
  secretError.value = ''
  secretLoading.value = false
}

async function showPassword(account: ManyibaoAccount) {
  clearSecret()
  secretName.value = account.username
  secretDialog.value = true
  secretLoading.value = true
  const request = new AbortController()
  secretRequest = request
  const { signal } = request
  try {
    const { data } = await manyibaoApi.password(account.id, signal)
    if (signal.aborted || !secretDialog.value) return
    secret.value = data.password
    secretTimer = setTimeout(() => {
      secretDialog.value = false
      clearSecret()
    }, passwordVisibleMs)
  } catch (cause) {
    if (!signal.aborted) secretError.value = errorMessage(cause)
  } finally {
    if (secretRequest === request) {
      secretRequest = undefined
      secretLoading.value = false
    }
  }
}

async function remove(account: ManyibaoAccount) {
  if (busy.value) return
  try {
    await ElMessageBox.confirm(
      `删除“${account.username}”及保存的密码、备注、盘点记录、台账和货单缓存？此操作无法撤销。`,
      '删除满意堡账号',
      {
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        type: 'warning',
      },
    )
  } catch {
    return
  }
  busy.value = true
  error.value = ''
  try {
    await manyibaoApi.delete(account.id)
    if (accounts.value.length === 1 && page.value > 1) page.value--
    ElMessage.success('满意堡账号已删除')
    await load()
    await stores.refresh()
    emit('changed')
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(() => {
  void load()
})
onBeforeUnmount(() => {
  listRequest?.abort()
  clearSecret()
  clearForm()
})
</script>

<template>
  <div class="manyibao-account-manager">
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <section class="surface table-surface" :aria-busy="loading">
      <div class="table-toolbar">
        <h2>
          我的账号 <span class="count-label">{{ total }} 个</span>
        </h2>
        <ElButton type="primary" :disabled="busy" @click="openEditor()"
          >添加满意堡账号</ElButton
        >
        <form
          class="search-controls manyibao-search"
          role="search"
          @submit.prevent="search"
        >
          <ElInput
            v-model="query"
            aria-label="搜索账号或备注"
            placeholder="搜索账号或备注"
            :maxlength="100"
            clearable
          />
          <ElButton native-type="submit" :disabled="busy || loading"
            >搜索</ElButton
          >
          <ElButton :disabled="busy || loading" @click="load">刷新</ElButton>
        </form>
      </div>
      <p v-if="loading" class="loading-label" role="status">正在加载账号…</p>
      <div v-else-if="error" class="manyibao-empty">
        <p>账号列表加载失败，请重试。</p>
        <ElButton @click="load">重新加载</ElButton>
      </div>
      <div v-else-if="!accounts.length" class="manyibao-empty">
        <h2>
          {{ appliedQuery ? '没有找到匹配的账号' : '添加你的第一个满意堡账号' }}
        </h2>
        <p class="description">
          {{
            appliedQuery
              ? '试试其他账号名称或备注。'
              : '保存账号、密码和门店备注，方便随时管理。'
          }}
        </p>
        <ElButton v-if="!appliedQuery" type="primary" @click="openEditor()"
          >添加账号</ElButton
        >
      </div>
      <div v-else class="table-scroll">
        <table class="users-table manyibao-table">
          <thead>
            <tr>
              <th scope="col">满意堡账号</th>
              <th scope="col">密码</th>
              <th scope="col">备注</th>
              <th scope="col">更新时间</th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="account in accounts" :key="account.id">
              <td class="manyibao-username">
                <span v-if="props.embedded">{{ account.username }}</span>
                <RouterLink v-else
                  class="text-link"
                  :to="{ name: 'inventory', query: { accountId: account.id } }"
                  >{{ account.username }}</RouterLink
                >
              </td>
              <td><span aria-label="密码已隐藏">••••••••</span></td>
              <td class="manyibao-remark">{{ account.remark || '—' }}</td>
              <td>{{ new Date(account.updatedAt).toLocaleString('zh-CN') }}</td>
              <td>
                <div class="row-actions">
                  <ElButton text :disabled="busy" @click="showPassword(account)"
                    >查看密码</ElButton
                  >
                  <ElButton text :disabled="busy" @click="openEditor(account)"
                    >编辑</ElButton
                  >
                  <ElButton
                    text
                    type="danger"
                    :disabled="busy"
                    @click="remove(account)"
                    >删除</ElButton
                  >
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="total > 20" class="table-pagination">
        <ElPagination
          v-model:current-page="page"
          :page-size="20"
          :total="total"
          layout="prev, pager, next"
          :disabled="busy || loading"
          @current-change="load"
        />
      </div>
    </section>

    <ElDialog
      :append-to-body="props.embedded"
      v-model="editing"
      :title="editId === null ? '添加满意堡账号' : '编辑满意堡账号'"
      width="min(520px, calc(100vw - 32px))"
      :close-on-click-modal="false"
      :close-on-press-escape="!busy"
      :show-close="!busy"
      @closed="clearForm"
    >
      <ElAlert
        v-if="formError"
        :title="formError"
        type="error"
        :closable="false"
        show-icon
      />
      <form
        class="account-form manyibao-form"
        aria-label="满意堡账号资料"
        novalidate
        @submit.prevent="save"
      >
        <label
          ><span><span class="account-required-mark" aria-hidden="true">*</span>满意堡账号</span><ElTooltip :visible="usernameInvalid" content="请填写满意堡账号" placement="bottom" popper-class="account-validation-bubble"><input
            ref="accountInput"
            aria-label="满意堡账号"
            v-model="form.username"
            required
            maxlength="256"
            autocomplete="off"
            :disabled="busy"
            :aria-invalid="usernameInvalid"
        /></ElTooltip></label>
        <label
          ><span><span v-if="editId === null" class="account-required-mark" aria-hidden="true">*</span>{{ editId === null ? '密码' : '新密码（留空保留原密码）'
          }}</span><ElTooltip :visible="passwordInvalid" content="请填写密码" placement="bottom" popper-class="account-validation-bubble"><input
            ref="passwordInput"
            :aria-label="editId === null ? '密码' : '新密码（留空保留原密码）'"
            v-model="form.password"
            :type="showInputPassword ? 'text' : 'password'"
            :required="editId === null"
            maxlength="4096"
            autocomplete="new-password"
            :disabled="busy"
            :aria-invalid="passwordInvalid"
        /></ElTooltip></label>
        <label class="checkbox-option"
          ><input
            v-model="showInputPassword"
            type="checkbox"
            :disabled="busy"
          />显示输入的密码</label
        >
        <label><span><span class="account-required-mark" aria-hidden="true">*</span>地区</span>
          <ElTooltip :visible="regionInvalid" content="请选择地区" placement="bottom" popper-class="account-validation-bubble">
            <ElSelect ref="regionSelect" v-model="form.region" filterable clearable :disabled="busy" placeholder="搜索省份或城市" aria-label="地区" aria-required="true" :aria-invalid="regionInvalid" style="width:100%">
              <ElOption v-for="option in regionOptions" :key="option.value" :value="option.value" :label="option.label" />
            </ElSelect>
          </ElTooltip>
        </label>
        <label
          >备注<textarea
            v-model="form.remark"
            rows="4"
            maxlength="2000"
            placeholder="例如门店名称、用途等（选填）"
            :disabled="busy"
          />
        </label>
        <div class="form-actions">
          <ElButton :disabled="busy" @click="editing = false">取消</ElButton
          ><ElButton type="primary" native-type="submit" :loading="busy"
            >保存账号</ElButton
          >
        </div>
      </form>
    </ElDialog>

    <ElDialog
      :append-to-body="props.embedded"
      v-model="secretDialog"
      title="查看满意堡密码"
      width="min(520px, calc(100vw - 32px))"
      @close="clearSecret"
    >
      <p class="description">{{ secretName }}</p>
      <p v-if="secretLoading" role="status">正在读取密码…</p>
      <ElAlert
        v-else-if="secretError"
        :title="secretError"
        type="error"
        :closable="false"
      />
      <template v-else>
        <label class="manyibao-secret-label"
          >保存的密码<input
            :value="secret"
            readonly
            aria-label="保存的密码"
            autocomplete="off"
        /></label>
        <p class="description">密码将在 30 秒后自动隐藏。</p>
      </template>
      <template #footer
        ><ElButton @click="secretDialog = false">关闭</ElButton></template
      >
    </ElDialog>
  </div>
</template>
