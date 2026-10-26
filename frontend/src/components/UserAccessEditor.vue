<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElMessage, ElTag } from 'element-plus'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { CurrentUser, Permission, Role } from '../types/auth'

const props = defineProps<{ user: CurrentUser }>()
const emit = defineEmits<{
  saved: [user: CurrentUser]
  busy: [value: boolean]
}>()
const auth = useAuthStore()
const roles = ref<Role[]>([])
const permissions = ref<Permission[]>([])
const roleIds = ref<number[]>([])
const permissionIds = ref<number[]>([])
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const manageable = computed(
  () =>
    auth.can('users:write') &&
    !props.user.superAdmin &&
    (auth.user?.superAdmin ||
      !props.user.roles.some((role) =>
        ['ADMIN', 'SUPER_ADMIN'].includes(role),
      )),
)
const assignableRoles = computed(() =>
  roles.value.filter(
    (role) =>
      role.code !== 'SUPER_ADMIN' &&
      (auth.user?.superAdmin || role.code !== 'ADMIN'),
  ),
)
const roleLabel = (code: string) =>
  ({ SUPER_ADMIN: '超级管理员', ADMIN: '管理员', USER: '普通用户' })[code] ||
  code

async function load() {
  if (!manageable.value) return
  loading.value = true
  error.value = ''
  try {
    const [roleResult, permissionResult] = await Promise.all([
      administrationApi.roles(),
      administrationApi.permissions(),
    ])
    roles.value = roleResult.data
    permissions.value = permissionResult.data
    roleIds.value = roles.value
      .filter((role) => props.user.roles.includes(role.code))
      .map((role) => role.id)
    permissionIds.value = permissions.value
      .filter((permission) =>
        (props.user.directPermissions || []).includes(permission.code),
      )
      .map((permission) => permission.id)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

async function save(kind: 'roles' | 'permissions') {
  saving.value = true
  emit('busy', true)
  error.value = ''
  try {
    const response =
      kind === 'roles'
        ? await administrationApi.updateUserRoles(props.user.id, roleIds.value)
        : await administrationApi.updateUserPermissions(
            props.user.id,
            permissionIds.value,
          )
    if (response.data.id === auth.user?.id) auth.replaceSession(response.data)
    emit('saved', response.data)
    ElMessage.success(kind === 'roles' ? '角色已更新' : '个人权限已更新')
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
    <div class="tag-list">
      <ElTag v-for="role in user.roles" :key="role" effect="plain">{{
        roleLabel(role)
      }}</ElTag>
    </div>
    <p v-if="user.superAdmin" class="description">
      内置 admin 始终拥有全部权限，身份与授权不可更改。
    </p>
    <p v-else-if="!manageable" class="description">
      {{
        user.roles.includes('ADMIN')
          ? '管理员的角色和权限由超级管理员维护。'
          : '角色与权限由具有用户管理权限的人员维护，无法自行提升权限。'
      }}
    </p>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      class="page-alert"
    />
    <p v-if="loading" role="status">正在加载授权选项…</p>
    <template v-if="manageable && !loading && roles.length">
      <h3>所属角色</h3>
      <fieldset class="checkbox-stack" :disabled="saving">
        <legend class="sr-only">用户角色</legend>
        <label
          v-for="role in assignableRoles"
          :key="role.id"
          class="checkbox-option"
        >
          <input v-model="roleIds" type="checkbox" :value="role.id" />
          <span>{{ role.name }}</span>
        </label>
      </fieldset>
      <ElButton
        class="role-save"
        type="primary"
        :loading="saving"
        :disabled="!roleIds.length"
        @click="save('roles')"
        >保存角色</ElButton
      >
      <h3>个人额外权限</h3>
      <p class="description">
        仅影响此用户；取消额外授权不会移除角色本身包含的权限。
      </p>
      <fieldset class="checkbox-stack" :disabled="saving">
        <legend class="sr-only">个人额外权限</legend>
        <label
          v-for="permission in permissions"
          :key="permission.id"
          class="checkbox-option"
        >
          <input
            v-model="permissionIds"
            type="checkbox"
            :value="permission.id"
            :disabled="
              !auth.can(permission.code) &&
              !permissionIds.includes(permission.id)
            "
          />
          <span>{{ permission.name }}</span>
        </label>
      </fieldset>
      <ElButton
        class="role-save"
        type="primary"
        :loading="saving"
        @click="save('permissions')"
        >保存个人权限</ElButton
      >
    </template>
    <h3>当前有效权限</h3>
    <div v-if="user.permissions.length" class="tag-list">
      <ElTag
        v-for="code in user.permissions"
        :key="code"
        type="info"
        effect="plain"
      >
        {{
          permissions.find((permission) => permission.code === code)?.name ||
          code
        }}
      </ElTag>
    </div>
    <p v-else class="muted">暂无管理权限，可以维护自己的资料和密码。</p>
    <ElButton v-if="manageable && error" :loading="loading" @click="load"
      >重新加载</ElButton
    >
  </div>
</template>
