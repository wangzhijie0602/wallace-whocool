<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElMessage, ElOption, ElSelect, ElTag } from 'element-plus'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { CurrentUser, Role } from '../types/auth'
import { canAssignRole, canManageUser, permissionLabel, roleName, userManagementPermission } from '../utils/roles'

const props = defineProps<{ user: CurrentUser }>()
const emit = defineEmits<{
  saved: [user: CurrentUser]
  busy: [value: boolean]
}>()
const auth = useAuthStore()
const roles = ref<Role[]>([])
const roleIds = ref<number[]>([])
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const manageable = computed(() => auth.can(userManagementPermission) && canManageUser(auth.user, props.user))
const assignableRoles = computed(() =>
  roles.value.filter(role => canAssignRole(auth.user, role)),
)
const readOnlyRoles = computed(() =>
  props.user.roles.filter(code => !assignableRoles.value.some(role => role.code === code)),
)
async function load() {
  if (!manageable.value || loading.value || saving.value) return
  loading.value = true
  error.value = ''
  try {
    roles.value = (await administrationApi.roles()).data
    roleIds.value = assignableRoles.value
      .filter((role) => props.user.roles.includes(role.code))
      .map((role) => role.id)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

async function save() {
  // 角色选项未就绪或权限已失效时，不提交空的角色清单。
  if (!manageable.value || loading.value || saving.value || error.value || !assignableRoles.value.length) return
  saving.value = true
  emit('busy', true)
  error.value = ''
  try {
    const response = await administrationApi.updateUserRoles(props.user.id, roleIds.value)
    emit('saved', response.data)
    ElMessage.success('角色已更新')
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    saving.value = false
    emit('busy', false)
  }
}

onMounted(load)
</script>

<template>
  <div class="access-editor" :aria-busy="loading">
    <div v-if="!manageable && user.roles.length" class="tag-list">
      <ElTag v-for="role in user.roles" :key="role" effect="plain">{{
        roleName(user, role)
      }}</ElTag>
    </div>
    <p v-if="!user.superAdmin && !manageable" class="description">
      角色与权限由具有用户管理权限的人员维护，无法自行提升权限。
    </p>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      class="page-alert"
    />
    <p v-if="loading" role="status">正在加载授权选项…</p>
    <h3>当前权限</h3>
    <div v-if="user.permissions.length" class="tag-list">
      <ElTag v-for="code in user.permissions" :key="code" size="small" effect="plain">
        {{ permissionLabel(user.permissionNames?.[code] ?? code) }}
      </ElTag>
    </div>
    <p v-else class="muted">暂无管理权限，可以维护自己的资料和密码。</p>
    <template v-if="manageable && !loading && !error">
      <h3>所属角色</h3>
      <p v-if="readOnlyRoles.length" class="description">
        只读角色：{{ readOnlyRoles.map(code => roleName(user, code)).join('、') }}
      </p>
      <p v-if="!assignableRoles.length" class="description">暂无可分配角色。</p>
      <ElSelect
        v-else
        v-model="roleIds"
        aria-label="所属角色"
        placeholder="选择角色"
        placement="top-start"
        multiple
        filterable
        clearable
        :disabled="saving"
      >
        <ElOption
          v-for="role in assignableRoles"
          :key="role.id"
          :label="role.name"
          :value="role.id"
        />
      </ElSelect>
      <ElButton
        v-if="assignableRoles.length"
        class="role-save"
        type="primary"
        :loading="saving"
        @click="save"
        >保存</ElButton
      >
    </template>
    <ElButton v-if="manageable && error" :loading="loading" @click="load"
      >重新加载</ElButton
    >
  </div>
</template>
