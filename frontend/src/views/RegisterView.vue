<script setup lang="ts">
import { reactive, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import AuthLayout from '../layouts/AuthLayout.vue'
import { authApi } from '../api/auth'
import { errorMessage } from '../api/errors'

const router = useRouter()
const form = reactive({
  displayName: '',
  email: '',
  password: '',
  confirmation: '',
})
const pending = ref(false)
const error = ref('')

async function submit() {
  if (form.password !== form.confirmation) {
    error.value = '两次输入的密码不一致。'
    return
  }
  pending.value = true
  error.value = ''
  try {
    await authApi.register({
      displayName: form.displayName,
      email: form.email,
      password: form.password,
    })
    form.password = ''
    form.confirmation = ''
    await router.push({ name: 'login', query: { registered: '1' } })
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <AuthLayout>
    <p class="eyebrow">创建账号</p>
    <h1 class="form-title">加入工作空间</h1>
    <p class="description">填写以下信息，创建你的账号。</p>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <form class="account-form" @submit.prevent="submit">
      <label for="displayName">
        姓名或昵称
        <input
          id="displayName"
          v-model="form.displayName"
          autocomplete="nickname"
          minlength="2"
          maxlength="40"
          placeholder="2–40 个字符"
          required
          :disabled="pending"
        />
      </label>
      <label for="email">
        邮箱
        <input
          id="email"
          v-model="form.email"
          type="email"
          autocomplete="username"
          maxlength="254"
          placeholder="请输入邮箱"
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
          autocomplete="new-password"
          minlength="12"
          maxlength="128"
          placeholder="12–128 个字符"
          required
          :disabled="pending"
        />
      </label>
      <label for="confirmation">
        确认密码
        <input
          id="confirmation"
          v-model="form.confirmation"
          type="password"
          autocomplete="new-password"
          minlength="12"
          maxlength="128"
          placeholder="再次输入密码"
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
        创建账号
      </ElButton>
    </form>
    <p class="form-switch">
      已经有账号？
      <RouterLink to="/login">返回登录</RouterLink>
    </p>
  </AuthLayout>
</template>
