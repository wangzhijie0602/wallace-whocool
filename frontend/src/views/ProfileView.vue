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
  email: auth.user?.email || '',
  displayName: auth.user?.displayName || '',
  currentPassword: '',
})
const password = reactive({
  currentPassword: '',
  newPassword: '',
  confirmation: '',
})
const saving = ref<'profile' | 'password' | null>(null)
const accessBusy = ref(false)
const error = ref('')

async function save(kind: 'profile' | 'password') {
  error.value = ''
  if (kind === 'password' && password.newPassword !== password.confirmation) {
    error.value = '两次输入的新密码不一致。'
    return
  }
  saving.value = kind
  try {
    if (kind === 'profile') await authApi.updateProfile(profile)
    else
      await authApi.changePassword({
        currentPassword: password.currentPassword,
        newPassword: password.newPassword,
      })
    profile.currentPassword = ''
    password.currentPassword = ''
    password.newPassword = ''
    password.confirmation = ''
    auth.clear()
    ElMessage.success('修改成功，已有登录已退出，请重新登录')
    await router.replace({ name: 'login' })
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    saving.value = null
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
                ? '登录用户名固定为 admin，邮箱可以绑定或修改。'
                : '邮箱账号修改邮箱后，使用新邮箱登录。'
            }}保存后需要重新登录。
          </p>
          <form
            class="account-form"
            aria-label="个人资料"
            @submit.prevent="save('profile')"
          >
            <label
              >显示名称<input
                v-model="profile.displayName"
                required
                minlength="2"
                maxlength="40"
                autocomplete="nickname"
                :disabled="saving !== null || accessBusy"
            /></label>
            <label
              >邮箱<input
                v-model="profile.email"
                type="email"
                required
                maxlength="254"
                autocomplete="email"
                :disabled="saving !== null || accessBusy"
            /></label>
            <label
              >当前密码<input
                v-model="profile.currentPassword"
                type="password"
                required
                maxlength="128"
                autocomplete="current-password"
                :disabled="saving !== null || accessBusy"
            /></label>
            <ElButton
              type="primary"
              native-type="submit"
              :loading="saving === 'profile'"
              :disabled="saving !== null || accessBusy"
              >保存资料</ElButton
            >
          </form>
        </article>
        <article class="surface">
          <h2>修改密码</h2>
          <p class="description">
            新密码为 12–128 个字符。修改后，所有设备上的已有登录都会失效。
          </p>
          <form
            class="account-form"
            aria-label="修改密码"
            @submit.prevent="save('password')"
          >
            <label
              >当前密码<input
                v-model="password.currentPassword"
                type="password"
                required
                maxlength="128"
                autocomplete="current-password"
                :disabled="saving !== null || accessBusy"
            /></label>
            <label
              >新密码<input
                v-model="password.newPassword"
                type="password"
                required
                minlength="12"
                maxlength="128"
                autocomplete="new-password"
                :disabled="saving !== null || accessBusy"
            /></label>
            <label
              >确认新密码<input
                v-model="password.confirmation"
                type="password"
                required
                minlength="12"
                maxlength="128"
                autocomplete="new-password"
                :disabled="saving !== null || accessBusy"
            /></label>
            <ElButton
              type="primary"
              native-type="submit"
              :loading="saving === 'password'"
              :disabled="saving !== null || accessBusy"
              >更新密码</ElButton
            >
          </form>
        </article>
        <article class="surface" :inert="saving !== null || undefined">
          <h2>角色与权限</h2>
          <UserAccessEditor :user="auth.user" @busy="accessBusy = $event" />
        </article>
      </div>
    </section>
  </AppShell>
</template>
