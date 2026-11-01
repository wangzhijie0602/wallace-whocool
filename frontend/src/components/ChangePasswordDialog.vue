<script setup lang="ts">
import { onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElAlert, ElButton, ElDialog, ElMessage } from 'element-plus'
import { authApi } from '../api/auth'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const auth = useAuthStore(), router = useRouter()
const form = reactive({ currentPassword: '', newPassword: '', confirmation: '' })
const saving = ref(false), error = ref('')

function clear() {
  form.currentPassword = ''; form.newPassword = ''; form.confirmation = ''; error.value = ''
}
function close() {
  if (saving.value) return
  clear()
  emit('update:modelValue', false)
}
async function save() {
  if (saving.value) return
  error.value = ''
  if (form.newPassword !== form.confirmation) {
    error.value = '两次输入的新密码不一致。'
    return
  }
  saving.value = true
  try {
    await authApi.changePassword({ currentPassword: form.currentPassword, newPassword: form.newPassword })
    clear()
    emit('update:modelValue', false)
    auth.clear()
    ElMessage.success('修改成功，已有登录已退出，请重新登录')
    await router.replace({ name: 'login' })
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally { saving.value = false }
}

watch(() => props.modelValue, () => { if (!saving.value) clear() })
onBeforeUnmount(clear)
</script>

<template>
  <ElDialog :model-value="modelValue" title="修改密码" width="min(480px, calc(100vw - 32px))" class="change-password-dialog" :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving" destroy-on-close @update:model-value="value => { if (!value) close() }">
    <p class="description">新密码为 12–128 个字符。修改后，所有设备上的已有登录都会失效。</p>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
    <form class="account-form" aria-label="修改密码" @submit.prevent="save">
      <label>当前密码<input v-model="form.currentPassword" type="password" required maxlength="128" autocomplete="current-password" :disabled="saving" /></label>
      <label>新密码<input v-model="form.newPassword" type="password" required minlength="12" maxlength="128" autocomplete="new-password" :disabled="saving" /></label>
      <label>确认新密码<input v-model="form.confirmation" type="password" required minlength="12" maxlength="128" autocomplete="new-password" :disabled="saving" /></label>
      <div class="form-actions"><ElButton :disabled="saving" @click="close">取消</ElButton><ElButton type="primary" native-type="submit" :loading="saving" :disabled="saving">更新密码</ElButton></div>
    </form>
  </ElDialog>
</template>

<style scoped>
.description { margin-top: 0; }
.account-form { gap: 20px; }
</style>
