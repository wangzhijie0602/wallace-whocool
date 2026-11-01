<script setup lang="ts">
import { ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { errorMessage } from '../api/errors'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const leaving = ref(false)
const error = ref('')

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
    <main class="workspace">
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
