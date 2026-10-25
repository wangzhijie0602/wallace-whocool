<script setup lang="ts">
import { reactive, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AuthLayout from '../layouts/AuthLayout.vue'
import { useAuthStore } from '../stores/auth'
import { errorMessage } from '../api/errors'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const form = reactive({ account: '', password: '' })
const pending = ref(false)
const error = ref('')

async function submit() {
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
      v-if="route.query.registered"
      title="注册成功，请使用新账号登录。"
      type="success"
      :closable="false"
      show-icon
      class="page-alert"
    />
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
        登录账号
        <input
          id="account"
          v-model="form.account"
          type="text"
          autocomplete="username"
          maxlength="254"
          placeholder="邮箱或管理员用户名"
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
      <ElButton
        class="full-width"
        type="primary"
        native-type="submit"
        :loading="pending"
      >
        登录
      </ElButton>
    </form>
    <p class="form-switch">
      还没有账号？
      <RouterLink to="/register">立即注册</RouterLink>
    </p>
  </AuthLayout>
</template>
