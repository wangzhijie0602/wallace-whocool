<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElAlert, ElButton, ElMessage, ElTag } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import UserAccessEditor from '../components/UserAccessEditor.vue'
import { authApi } from '../api/auth'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const router = useRouter()
const profile = reactive({
  username: auth.user?.username || '',
  email: auth.user?.email || '',
  displayName: auth.user?.displayName || '',
  currentPassword: '',
})
const saving = ref(false)
const accessBusy = ref(false)
const error = ref('')

async function saveProfile() {
  if (saving.value) return
  error.value = ''
  saving.value = true
  try {
    const { username, ...details } = profile
    await authApi.updateProfile(auth.user?.superAdmin ? { ...details, username } : details)
    profile.currentPassword = ''
    auth.clear()
    ElMessage.success('修改成功，已有登录已退出，请重新登录')
    await router.replace({ name: 'login' })
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <AppShell>
    <section class="page-heading">
      <p class="eyebrow">我的空间</p>
      <h1>个人主页</h1>
      <p class="description">维护个人资料、登录安全与访问权限。</p>
    </section>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <section v-if="auth.user" class="profile-layout">
      <aside class="surface profile-summary">
        <div class="profile-avatar" aria-hidden="true">
          {{ auth.user.displayName.slice(0, 1) }}
        </div>
        <h2>{{ auth.user.displayName }}</h2>
        <p class="description">{{ auth.user.username }}</p>
        <ElTag :type="auth.user.superAdmin ? 'warning' : 'success'">
          {{ auth.user.superAdmin ? '内置超级管理员' : '账号正常' }}
        </ElTag>
        <p class="description">
          加入于 {{ new Date(auth.user.createdAt).toLocaleDateString('zh-CN') }}
        </p>
      </aside>
      <div class="profile-sections">
        <article class="surface">
          <h2>个人资料</h2>
          <p class="description">
            {{
              auth.user.superAdmin
                ? '可以修改登录用户名，邮箱可选。'
                : '邮箱账号修改邮箱后，使用新邮箱登录。'
            }}保存后需要重新登录。
          </p>
          <form
            class="account-form"
            aria-label="个人资料"
            @submit.prevent="saveProfile"
          >
            <label v-if="auth.user.superAdmin"
              >登录用户名<input
                v-model.trim="profile.username"
                required
                minlength="3"
                maxlength="40"
                pattern="[A-Za-z][A-Za-z0-9._\-]{2,39}"
                title="使用 3–40 个字符，以字母开头，可包含字母、数字、点、下划线和连字符"
                autocomplete="username"
                :disabled="saving || accessBusy"
            /></label>
            <label
              >显示名称<input
                v-model="profile.displayName"
                required
                minlength="2"
                maxlength="40"
                autocomplete="nickname"
                :disabled="saving || accessBusy"
            /></label>
            <label
              >邮箱<input
                v-model="profile.email"
                type="email"
                :required="!auth.user.superAdmin"
                maxlength="254"
                autocomplete="email"
                :disabled="saving || accessBusy"
            /></label>
            <label
              >当前密码<input
                v-model="profile.currentPassword"
                type="password"
                required
                maxlength="128"
                autocomplete="current-password"
                :disabled="saving || accessBusy"
            /></label>
            <ElButton
              type="primary"
              native-type="submit"
              :loading="saving"
              :disabled="saving || accessBusy"
              >保存资料</ElButton
            >
          </form>
        </article>
        <article class="surface" :inert="saving || undefined">
          <h2>角色与权限</h2>
          <UserAccessEditor :user="auth.user" @busy="accessBusy = $event" />
        </article>
      </div>
    </section>
  </AppShell>
</template>
