<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElDialog, ElInput, ElMessage, ElMessageBox, ElTag } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { Permission, Role } from '../types/auth'
import { refreshRouteAccess } from '../router'

const auth = useAuthStore()
const roles = ref<Role[]>([])
const permissions = ref<Permission[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const dialogError = ref('')
const dialogOpen = ref(false)
const mode = ref<'create' | 'edit' | 'view'>('view')
const activeRole = ref<Role | null>(null)
const name = ref('')
const permissionIds = ref<number[]>([])
const builtIn = (role: Role) => role.code === 'SUPER_ADMIN'
const canEdit = (role: Role) => auth.can('roles:write') && !builtIn(role)
const canDelete = (role: Role) => auth.can('roles:delete') && !builtIn(role) &&
  role.permissions.every(permission => auth.can(permission.code))
const dialogTitle = computed(() => ({ create: '新建角色', edit: '编辑角色', view: '角色详情' })[mode.value])
const permissionGroups = computed(() => {
  const groups = new Map<string, { permission: Permission; label: string }[]>([
    ['店铺运营', []], ['日常运营', []], ['网站管理', []],
  ])
  for (const permission of permissions.value) {
    const [prefix, label] = permission.name.split(' · ', 2)
    const group = prefix && groups.has(prefix) ? prefix : '网站管理'
    groups.get(group)!.push({ permission, label: label ?? permission.name })
  }
  return [...groups].filter(([, items]) => items.length)
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [roleResult, permissionResult] = await Promise.all([
      administrationApi.roles(),
      administrationApi.permissions(),
    ])
    roles.value = roleResult.data
    permissions.value = permissionResult.data
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

function open(nextMode: typeof mode.value, role: Role | null = null) {
  mode.value = nextMode
  activeRole.value = role
  name.value = role?.name ?? ''
  permissionIds.value = role?.permissions.map(permission => permission.id) ?? []
  dialogError.value = ''
  dialogOpen.value = true
}

async function save() {
  if (busy.value || !name.value.trim()) return
  const role = activeRole.value
  const creating = mode.value === 'create'
  if (creating ? !auth.can('roles:create') : !role || mode.value !== 'edit' || !canEdit(role)) return
  busy.value = true
  dialogError.value = ''
  try {
    const payload = { name: name.value.trim(), permissionIds: permissionIds.value }
    if (creating) await administrationApi.createRole(payload)
    else await administrationApi.updateRole(role!.id, payload)
    dialogOpen.value = false
    ElMessage.success(creating ? '角色已创建' : '角色已更新')
    await refreshRouteAccess()
    if (auth.can('roles:read')) await load()
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

async function remove(role: Role) {
  if (busy.value || !canDelete(role)) return
  try {
    await ElMessageBox.confirm(`确定删除「${role.name}」？`, '删除角色', {
      type: 'warning',
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  busy.value = true
  error.value = ''
  try {
    await administrationApi.deleteRole(role.id)
    ElMessage.success('角色已删除')
    await load()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <AppShell>
    <section class="page-heading">
      <h1>权限管理</h1>
      <p class="description">通过角色授予用户页面访问和操作权限。</p>
    </section>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
    <div class="section-toolbar">
      <span class="muted">{{ roles.length }} 个角色</span>
      <div class="row-actions">
        <ElButton :loading="loading" :disabled="busy" @click="load">刷新</ElButton>
        <ElButton v-if="auth.can('roles:create')" type="primary" :disabled="loading || busy" @click="open('create')">
          新建角色
        </ElButton>
      </div>
    </div>
    <section class="surface table-surface" :aria-busy="loading">
      <div class="table-scroll">
        <table class="users-table roles-table" aria-label="角色列表">
          <thead><tr><th scope="col">角色名称</th><th scope="col">权限</th><th scope="col">操作</th></tr></thead>
          <tbody>
            <tr v-if="!roles.length"><td colspan="3">{{ loading ? '正在加载角色…' : '暂无角色' }}</td></tr>
            <tr v-for="role in roles" :key="role.id">
              <td>
                <strong class="role-name">{{ role.name }}</strong>
                <ElTag v-if="builtIn(role)" size="small" effect="plain" type="info">内置</ElTag>
              </td>
              <td>
                <div v-if="role.code === 'SUPER_ADMIN'">全部权限</div>
                <div v-else-if="role.permissions.length" class="tag-list">
                  <ElTag v-for="permission in role.permissions.slice(0, 3)" :key="permission.id" size="small" effect="plain">
                    {{ permission.name }}
                  </ElTag>
                  <span v-if="role.permissions.length > 3" class="muted">共 {{ role.permissions.length }} 项</span>
                </div>
                <span v-else class="muted">未绑定权限</span>
              </td>
              <td>
                <div class="row-actions">
                  <ElButton link :disabled="loading || busy" @click="open('view', role)">查看</ElButton>
                  <ElButton v-if="canEdit(role)" link type="primary" :disabled="loading || busy" @click="open('edit', role)">编辑</ElButton>
                  <ElButton v-if="canDelete(role)" link type="danger" :disabled="loading || busy" @click="remove(role)">删除</ElButton>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
    <ElDialog v-model="dialogOpen" :title="dialogTitle" width="min(640px, calc(100vw - 32px))"
      :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
      <ElAlert v-if="dialogError" :title="dialogError" type="error" :closable="false" show-icon class="page-alert" />
      <form @submit.prevent="save">
        <label class="role-field">
          角色名称
          <ElInput v-model="name" maxlength="80" :readonly="mode === 'view'" :disabled="busy" />
        </label>
        <h3 class="permission-heading">绑定权限</h3>
        <fieldset v-for="[group, items] in permissionGroups" :key="group" class="permission-group"
          :disabled="busy || mode === 'view'">
          <legend>{{ group }}</legend>
          <label v-for="{ permission, label } in items" :key="permission.id" class="checkbox-option">
            <input v-model="permissionIds" type="checkbox" :value="permission.id" :disabled="!auth.can(permission.code)" />
            <span>{{ label }}</span>
          </label>
        </fieldset>
      </form>
      <template #footer>
        <ElButton :disabled="busy" @click="dialogOpen = false">{{ mode === 'view' ? '关闭' : '取消' }}</ElButton>
        <ElButton v-if="mode !== 'view'" type="primary" :disabled="!name.trim()" :loading="busy" @click="save">保存角色</ElButton>
      </template>
    </ElDialog>
  </AppShell>
</template>

<style scoped>
.roles-table { min-width: 480px; }
.role-name { margin-right: 8px; overflow-wrap: anywhere; }
.roles-table .tag-list { align-items: center; }
.role-field { display: grid; gap: 8px; }
.permission-heading { margin: 24px 0 12px; font-size: 15px; }
.permission-group {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(145px, 1fr));
  gap: 8px;
  margin: 0 0 12px;
  padding: 8px 12px 12px;
  border: 1px solid #dde5da;
  border-radius: 8px;
}
.permission-group legend { padding: 0 4px; font-weight: 600; }
</style>
