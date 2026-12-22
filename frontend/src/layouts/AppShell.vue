<script setup lang="ts">
import { computed, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus'
import type { ManyibaoAccount } from '../api/manyibao'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'
import ManyibaoAccountDialog from '../components/ManyibaoAccountDialog.vue'
import ChangePasswordDialog from '../components/ChangePasswordDialog.vue'
import AiAssistant from '../components/AiAssistant.vue'
import BackgroundTaskBell from '../components/BackgroundTaskBell.vue'
import HomeIcon from '../components/HomeIcon.vue'
import { errorMessage } from '../api/errors'
import { useMediaQuery } from '../composables/useMediaQuery'
import { canAccessRoute } from '../router'

const auth = useAuthStore()
const stores = useManyibaoStore()
const props = defineProps<{ beforeStoreChange?: () => Promise<boolean> }>()
const router = useRouter()
const route = useRoute()
const standaloneDetail = computed(() => route.meta.standaloneDetail === true)
// 独立详情页可能从另一门店的新标签打开，不能复用工作区上次选择的账号。
const assistantAccount = computed(() => standaloneDetail.value ? Number(route.params.accountId) : stores.selectedAccount?.id)
const siteIcon = `${import.meta.env.BASE_URL}favicon.svg`
// 悬停只用于宽屏且支持悬停的设备，窄屏和触屏始终使用点按。
const hoverNavigation = useMediaQuery('(min-width: 761px) and (hover: hover)')
const navigationTrigger = computed(() => hoverNavigation.value ? 'hover' : 'click')
const navigationGroups = computed(() => [
  { label: '店铺运营', items: [
    { label: '盘点', name: 'inventory' },
    { label: '要货', name: 'demand' },
    { label: '销售', name: 'sales' },
    { label: '报废', name: 'scrap' },
  ] },
  { label: '日常运营', items: [
    { label: '腌制', name: 'marinade' },
    { label: '工时', name: 'work-hours' },
    { label: '排班', name: 'schedules' },
  ] },
  { label: '网站管理', items: [
    { label: '用户管理', name: 'users' },
    { label: '角色管理', name: 'roles' },
    { label: 'AI 调用设置', name: 'ai-settings' },
    { label: '货物资料', name: 'catalog' },
  ] },
].map(group => ({
  ...group,
  items: group.items.filter(item => canAccessRoute(router.resolve({ name: item.name }).meta)),
})).filter(group => group.items.length))
const leaving = ref(false)
const error = ref('')
const storeDropdown = ref<InstanceType<typeof ElDropdown>>()
const profileDropdown = ref<InstanceType<typeof ElDropdown>>()
const passwordOpen = ref(false)
const storeLabel = (account: ManyibaoAccount) => account.storeName || account.remark || account.username
const currentStoreLabel = computed(() => stores.selectedAccount ? storeLabel(stores.selectedAccount)
  : stores.loading ? '正在加载门店…' : stores.error ? '门店不可用' : '暂无门店')

function navigate(name: string, _item: unknown, event: MouseEvent | KeyboardEvent) {
  if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || ('button' in event && event.button !== 0)) return
  event.preventDefault()
  void router.push({ name })
}

async function changeStore(value: number | string) {
  if (value === 'manage') { stores.managerOpen = true; return }
  const id = Number(value)
  if (!id || id === stores.selectedId) return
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
      <img class="header-site-icon" :src="siteIcon" alt="Wallace WhoCool" width="26" height="26" />
      <nav v-if="!standaloneDetail" class="main-nav" aria-label="主导航">
        <RouterLink class="header-home-link" to="/" exact-active-class="active"><HomeIcon />首页</RouterLink>
        <ElDropdown v-for="group in navigationGroups" :key="group.label" class="main-nav-group"
          :trigger="navigationTrigger" placement="bottom-start" popper-class="header-nav-popper"
          :show-arrow="false" :show-timeout="0" :hide-timeout="180" @command="navigate">
          <button type="button" class="main-nav-trigger" :class="{ active: group.items.some(item => item.name === route.name) }">
            {{ group.label }}
            <svg class="main-nav-chevron" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg>
          </button>
          <template #dropdown>
            <ElDropdownMenu class="header-nav-menu">
              <ElDropdownItem v-for="item in group.items" :key="item.name" :command="item.name"
                :aria-current="route.name === item.name ? 'page' : undefined">
                <a :href="router.resolve({ name: item.name }).href" tabindex="-1">{{ item.label }}</a>
              </ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
      </nav>
      <RouterLink v-else class="text-link header-home-link" to="/"><HomeIcon />首页</RouterLink>
      <div class="header-account">
        <ElDropdown v-if="!standaloneDetail" ref="storeDropdown" class="header-store-dropdown" trigger="click" placement="bottom-end" popper-class="header-store-popper" :show-arrow="false" :disabled="stores.loading" @command="changeStore">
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
        <AiAssistant v-if="auth.user && assistantAccount && auth.can('ai:use') && (auth.can('inventory:access') || auth.can('marinade:access') || auth.can('sales:access') || auth.can('scrap:access') || auth.can('demand:access'))"
          :key="auth.user.id" :account-id="assistantAccount" :standalone="standaloneDetail" @change-store="changeStore" />
        <BackgroundTaskBell v-if="auth.user" :key="auth.user.id" />
        <ElDropdown ref="profileDropdown" trigger="click" placement="bottom-end" popper-class="header-profile-popper" :show-arrow="false" :disabled="leaving" @command="accountAction">
          <ElButton class="profile-menu-trigger" aria-label="账号菜单" :title="auth.user?.username" :disabled="leaving" @keydown.esc.stop="profileDropdown?.handleClose()">
            <span class="account-avatar" aria-hidden="true">{{ auth.user?.username.slice(0, 1) }}</span>
          </ElButton>
          <template #dropdown>
            <ElDropdownMenu class="header-profile-menu" @keydown.esc.stop="profileDropdown?.handleClose()">
              <li v-if="auth.user" class="header-profile-username" role="none">{{ auth.user.username }}</li>
              <ElDropdownItem command="profile" :disabled="leaving">个人主页</ElDropdownItem>
              <ElDropdownItem command="password" :disabled="leaving">修改密码</ElDropdownItem>
              <ElDropdownItem command="logout" divided :disabled="leaving">退出登录</ElDropdownItem>
            </ElDropdownMenu>
          </template>
        </ElDropdown>
      </div>
    </header>
    <ManyibaoAccountDialog v-if="!standaloneDetail" v-model="stores.managerOpen" />
    <ChangePasswordDialog v-model="passwordOpen" />
    <main class="workspace" :class="{ 'workspace-detail': standaloneDetail }">
      <ElAlert v-if="!standaloneDetail && stores.error" :title="stores.error" type="error" :closable="false" show-icon class="page-alert">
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
