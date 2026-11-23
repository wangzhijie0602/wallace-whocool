<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AuthLayout from '../layouts/AuthLayout.vue'
import { useAuthStore } from '../stores/auth'
import { errorMessage } from '../api/errors'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const form = reactive({ account: '', password: '', rememberMe: false })
const pending = ref(false)
const error = ref('')

async function submit() {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try {
    await auth.login(form)
    form.password = ''
    await router.push({ name: 'home' })
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <AuthLayout>
    <p class="eyebrow">登录账号</p>
    <h1 class="form-title">欢迎回来</h1>
    <p class="description">登录后，继续你的工作。</p>
    <ElAlert
      v-if="route.query.unavailable"
      title="暂时无法连接服务，请稍后重试。"
      type="warning"
      :closable="false"
      class="page-alert"
    />
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <form class="account-form" @submit.prevent="submit">
      <label for="account">
        用户名
        <input
          id="account"
          v-model="form.account"
          type="text"
          autocomplete="username"
          maxlength="254"
          placeholder="请输入用户名"
          required
          :disabled="pending"
        />
      </label>
      <label for="password">
        密码
        <input
          id="password"
          v-model="form.password"
          type="password"
          autocomplete="current-password"
          maxlength="128"
          placeholder="请输入密码"
          required
          :disabled="pending"
        />
      </label>
      <label class="remember-session">
        <input v-model="form.rememberMe" type="checkbox" :disabled="pending" />
        30 天免登录
      </label>
      <ElButton
        class="full-width"
        type="primary"
        native-type="submit"
        :loading="pending"
      >
        登录
      </ElButton>
    </form>
    <p class="form-switch">账号由管理员创建，如需使用请联系管理员。</p>
  </AuthLayout>
</template>

<style scoped>
.account-form .remember-session {
  display: flex;
  align-items: center;
  justify-self: start;
  cursor: pointer;
}
.account-form .remember-session input[type='checkbox'] {
  width: 16px;
  height: 16px;
  margin: 0;
  padding: 0;
  accent-color: #25675a;
}
</style>
