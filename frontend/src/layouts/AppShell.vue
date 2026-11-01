<script setup lang="ts">
import { ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import { errorMessage } from '../api/errors'

const auth = useAuthStore()
const stores = useManyibaoStore()
const props = defineProps<{ beforeStoreChange?: () => Promise<boolean> }>()
const router = useRouter()
const route = useRoute()
const leaving = ref(false)
const error = ref('')

async function changeStore(event: Event) {
  const select = event.target as HTMLSelectElement, value = select.value
  select.value = String(stores.selectedId ?? '')
  if (value === 'manage') { stores.managerOpen = true; return }
  const id = Number(value)
  if (!id || id === stores.selectedId) return
  // 独立台账绑定 URL 中的门店，切换时返回列表，由编辑器的离开守卫确认未保存内容。
  if (route.name === 'inventory-ledger') {
    await router.push({ name: 'inventory', query: { accountId: id } })
    return
  }
  if (props.beforeStoreChange && !(await props.beforeStoreChange())) return
  stores.select(id)
  if (route.query.accountId !== undefined)
    await router.replace({ query: { ...route.query, accountId: id } })
}

async function logout() {
  leaving.value = true
  error.value = ''
  try {
    await auth.logout()
    await router.push({ name: 'login' })
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    leaving.value = false
  }
}
</script>

<template>
  <div class="app-frame" :class="{ 'app-frame-full': route.meta.fullWidth === true }">
    <header class="app-header">
      <RouterLink class="brand" to="/">
        <span class="brand-mark">W</span>
        <span>
          华莱士弧酷
          <small>Wallace WhoCool</small>
        </span>
      </RouterLink>
      <nav class="main-nav" aria-label="主导航">
        <RouterLink to="/" exact-active-class="active">概览</RouterLink>
        <RouterLink to="/inventory" :class="{ active: route.path.startsWith('/inventory') }" active-class="active">盘点</RouterLink>
        <RouterLink to="/demand" active-class="active">要货</RouterLink>
        <RouterLink to="/sales" active-class="active">销售</RouterLink>
        <RouterLink to="/scrap" active-class="active">报废</RouterLink>
        <RouterLink to="/work-hours" :class="{ active: route.path.startsWith('/work-hours') }" active-class="active">工时</RouterLink>
        <RouterLink to="/schedules" active-class="active">排班</RouterLink>
        <RouterLink
          v-if="auth.can('users:read')"
          to="/users"
          active-class="active"
        >
          用户管理
        </RouterLink>
        <RouterLink
          v-if="auth.can('roles:read')"
          to="/roles"
          active-class="active"
        >
          权限管理
        </RouterLink>
        <RouterLink v-if="auth.catalogAdmin" to="/catalog" active-class="active">货物资料</RouterLink>
      </nav>
      <div class="header-account">
        <select class="header-store-select" aria-label="当前门店" :value="stores.selectedId ?? ''" :disabled="stores.loading" @change="changeStore">
          <option v-if="!stores.selectedAccount" value="" disabled>{{ stores.loading ? '正在加载门店…' : stores.error ? '门店不可用' : '暂无门店' }}</option>
          <option v-for="account in stores.accounts" :key="account.id" :value="account.id">{{ account.storeName || account.remark || account.username }} · {{ account.username }}</option>
          <option value="manage">管理门店</option>
        </select>
        <RouterLink
          class="profile-entry"
          to="/profile"
          aria-label="个人主页"
          active-class="active"
        >
          <span class="account-avatar" aria-hidden="true">{{
            auth.user?.displayName.slice(0, 1)
          }}</span>
          <span class="profile-entry-label">个人主页</span>
        </RouterLink>
        <ElButton text :loading="leaving" @click="logout">退出登录</ElButton>
      </div>
    </header>
    <ManyibaoAccountDialog v-model="stores.managerOpen" />
    <main class="workspace">
      <ElAlert v-if="stores.error" :title="stores.error" type="error" :closable="false" show-icon class="page-alert">
        <ElButton link type="primary" :loading="stores.loading" @click="stores.refresh">重新加载门店</ElButton>
      </ElAlert>
      <ElAlert
        v-if="error"
        :title="error"
        type="error"
        :closable="false"
        show-icon
        class="page-alert"
      />
      <ElAlert
        v-if="auth.sessionError"
        :title="auth.sessionError"
        type="warning"
        :closable="false"
        show-icon
        class="page-alert"
      />
      <slot />
    </main>
  </div>
</template>
