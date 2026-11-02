<script setup lang="ts">
import { computed, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus'
import type { ManyibaoAccount } from '../api/manyibao'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import ChangePasswordDialog from '../components/ChangePasswordDialog.vue'
import { errorMessage } from '../api/errors'

const auth = useAuthStore()
const stores = useManyibaoStore()
const props = defineProps<{ beforeStoreChange?: () => Promise<boolean>; hideNavigation?: boolean }>()
const router = useRouter()
const route = useRoute()
const leaving = ref(false)
const error = ref('')
const storeDropdown = ref<InstanceType<typeof ElDropdown>>()
const profileDropdown = ref<InstanceType<typeof ElDropdown>>()
const passwordOpen = ref(false)
const storeLabel = (account: ManyibaoAccount) => account.storeName || account.remark || account.username
const currentStoreLabel = computed(() => stores.selectedAccount ? storeLabel(stores.selectedAccount)
  : stores.loading ? '正在加载门店…' : stores.error ? '门店不可用' : '暂无门店')

async function changeStore(value: number | string) {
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
  if (leaving.value) return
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

async function accountAction(command: string) {
  if (leaving.value) return
  if (command === 'profile') await router.push({ name: 'profile' })
  else if (command === 'password') passwordOpen.value = true
  else if (command === 'logout') await logout()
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
      <nav v-if="!props.hideNavigation" class="main-nav" aria-label="主导航">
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
        <ElDropdown ref="storeDropdown" class="header-store-dropdown" trigger="click" placement="bottom-end" popper-class="header-store-popper" :show-arrow="false" :disabled="stores.loading" @command="changeStore">
          <ElButton class="header-store-select" :aria-label="`当前门店：${currentStoreLabel}`" :data-store-id="stores.selectedId ?? ''" :title="stores.selectedAccount ? `${currentStoreLabel} · ${stores.selectedAccount.username}` : currentStoreLabel" :loading="stores.loading" :disabled="stores.loading" @keydown.esc.stop="storeDropdown?.handleClose()">
            <span class="header-store-name">{{ currentStoreLabel }}</span>
            <svg class="header-store-chevron" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg>
          </ElButton>
          <template #dropdown>
            <ElDropdownMenu class="header-store-menu" @keydown.esc.stop="storeDropdown?.handleClose()">
              <ElDropdownItem v-if="!stores.selectedAccount" disabled>{{ currentStoreLabel }}</ElDropdownItem>
              <ElDropdownItem v-for="account in stores.accounts" :key="account.id" :command="account.id" :data-store-id="account.id" :class="{ 'is-current-store': account.id === stores.selectedId }" :aria-current="account.id === stores.selectedId ? 'true' : undefined" :aria-label="`${storeLabel(account)} · ${account.username}`">
                <span class="header-store-option-label">{{ storeLabel(account) }}<small>{{ account.username }}</small></span>
                <svg v-if="account.id === stores.selectedId" class="header-store-check" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m5 12 4 4L19 6" /></svg>
              </ElDropdownItem>
              <ElDropdownItem command="manage" divided class="header-store-manage">管理门店</ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
        <ElDropdown ref="profileDropdown" trigger="click" placement="bottom-end" popper-class="header-profile-popper" :show-arrow="false" :disabled="leaving" @command="accountAction">
          <ElButton class="profile-menu-trigger" aria-label="账号菜单" :title="auth.user?.displayName" :disabled="leaving" @keydown.esc.stop="profileDropdown?.handleClose()">
            <span class="account-avatar" aria-hidden="true">{{ auth.user?.displayName.slice(0, 1) }}</span>
          </ElButton>
          <template #dropdown>
            <ElDropdownMenu class="header-profile-menu" @keydown.esc.stop="profileDropdown?.handleClose()">
              <ElDropdownItem command="profile" :disabled="leaving">个人主页</ElDropdownItem>
              <ElDropdownItem command="password" :disabled="leaving">修改密码</ElDropdownItem>
              <ElDropdownItem command="logout" divided :disabled="leaving">退出登录</ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
      </div>
    </header>
    <ManyibaoAccountDialog v-model="stores.managerOpen" />
    <ChangePasswordDialog v-model="passwordOpen" />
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
