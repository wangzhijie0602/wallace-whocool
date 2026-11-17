<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElDialog, ElInput, ElMessage, ElMessageBox, ElOption, ElSelect, ElTag, ElTooltip } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import { useMediaQuery } from '../composables/useMediaQuery'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { Permission, Role } from '../types/auth'
import { permissionLabel, userManagementPermission } from '../utils/roles'
import { refreshRouteAccess } from '../router'

const auth = useAuthStore()
const roles = ref<Role[]>([])
const permissions = ref<Permission[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const dialogError = ref('')
const dialogOpen = ref(false)
const activeRole = ref<Role | null>(null)
const name = ref('')
const permissionIds = ref<number[]>([])
const assignableRoleIds = ref<number[]>([])
const canDelegate = computed(() => permissions.value.some(
  permission => permission.code === userManagementPermission && permissionIds.value.includes(permission.id),
))
const delegationOptions = computed(() => roles.value.filter(
  role => !role.protectedRole && !builtIn(role) && role.id !== activeRole.value?.id,
))
const builtIn = (role: Role) => role.code === 'SUPER_ADMIN'
const canEdit = (role: Role) => auth.user?.superAdmin && !builtIn(role)

function groupPermissions(items: Permission[]) {
  const groups = new Map<string, { permission: Permission; label: string }[]>([
    ['店铺运营', []], ['日常运营', []], ['网站管理', []],
  ])
  for (const permission of items) {
    const [prefix] = permission.name.split(' · ', 1)
    const group = prefix && groups.has(prefix) ? prefix : '网站管理'
    groups.get(group)!.push({ permission, label: permissionLabel(permission.name) })
  }
  return [...groups].filter(([, items]) => items.length)
}

const permissionGroups = computed(() => groupPermissions(permissions.value))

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

function open(role: Role | null = null) {
  activeRole.value = role
  name.value = role?.name ?? ''
  permissionIds.value = role?.permissions.map(permission => permission.id) ?? []
  assignableRoleIds.value = [...(role?.assignableRoleIds ?? [])]
  dialogError.value = ''
  dialogOpen.value = true
}

async function save() {
  if (busy.value || !name.value.trim()) return
  const role = activeRole.value
  if (role ? !canEdit(role) : !auth.user?.superAdmin) return
  busy.value = true
  dialogError.value = ''
  try {
    const payload = {
      name: name.value.trim(), permissionIds: permissionIds.value,
      assignableRoleIds: canDelegate.value ? assignableRoleIds.value : [],
    }
    if (role) {
      const selected = permissions.value.filter(permission => permissionIds.value.includes(permission.id))
      const additions = selected.filter(permission => !role.permissions.some(previous => previous.id === permission.id))
      const removals = role.permissions.filter(permission => !permissionIds.value.includes(permission.id))
      const becomesProtected = selected.some(permission => permission.code === userManagementPermission)
      if (additions.length || removals.length) {
        const summary = [
          `当前有 ${role.memberCount ?? 0} 个账号持有此角色。`,
          additions.length ? `新增 ${additions.map(permission => permission.name).join('、')}。` : '',
          removals.length ? `收回 ${removals.map(permission => permission.name).join('、')}。` : '',
          becomesProtected !== !!role.protectedRole
            ? `${role.membersWithoutOtherManagementRoles ?? 0} 个账号将${becomesProtected ? '成为账号管理员' : '转为普通账号'}。` : '',
          becomesProtected && role.delegatingRoleIds?.length
            ? `此角色将从 ${role.delegatingRoleIds.length} 份可分配清单中移除。` : '',
        ].filter(Boolean).join(' ')
        try {
          await ElMessageBox.confirm(summary, '确认角色权限变更', { confirmButtonText: '保存变更', cancelButtonText: '取消' })
        } catch {
          return
        }
      }
    }
    if (role) await administrationApi.updateRole(role.id, payload)
    else await administrationApi.createRole(payload)
    dialogOpen.value = false
    ElMessage.success(role ? '角色已更新' : '角色已创建')
    await refreshRouteAccess()
    if (auth.user?.superAdmin) await load()
  } catch (cause) {
    dialogError.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

async function remove(role: Role) {
  if (busy.value || !canEdit(role)) return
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

const compact = useMediaQuery('(max-width: 760px)')

onMounted(load)
</script>

<template>
  <AppShell>
    <section class="roles-page" aria-label="角色管理" :aria-busy="loading">
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon class="page-alert" />
      <div v-if="auth.user?.superAdmin" class="section-toolbar roles-toolbar">
        <ElButton type="primary" :disabled="loading || busy" @click="open()">
          新建角色
        </ElButton>
      </div>
      <div class="surface table-surface table-scroll mobile-record-scroll">
        <table class="users-table roles-table mobile-record-list" role="table" aria-label="角色列表">
          <thead role="rowgroup"><tr role="row"><th role="columnheader" scope="col">角色名称</th><th role="columnheader" scope="col">权限</th><th role="columnheader" scope="col" class="actions-column">操作</th></tr></thead>
          <tbody role="rowgroup">
            <tr role="row" v-if="!roles.length"><td role="cell" colspan="3" data-mobile="empty">{{ loading ? '正在加载角色…' : '暂无角色' }}</td></tr>
            <tr role="row" v-for="role in roles" :key="role.id">
              <td role="cell" data-mobile="title">
                <strong class="role-name">{{ role.name }}</strong>
              </td>
              <td role="cell" class="role-permission-cell" data-mobile="field">
                <details v-if="compact && role.permissions.length" class="role-permission-details">
                  <summary>权限 · {{ role.permissions.length }} 项</summary>
                  <fieldset v-for="[group, items] in groupPermissions(role.permissions)" :key="group" class="permission-group tag-list">
                    <legend>{{ group }}</legend>
                    <ElTag v-for="{ permission, label } in items" :key="permission.id" size="small" effect="plain">{{ label }}</ElTag>
                  </fieldset>
                </details>
                <ElTooltip v-else-if="role.permissions.length" :trigger="['hover', 'focus']"
                  effect="light" placement="bottom-start" :show-after="150">
                  <template #content>
                    <div class="role-permissions">
                      <fieldset v-for="[group, items] in groupPermissions(role.permissions)" :key="group" class="permission-group tag-list">
                        <legend>{{ group }}</legend>
                        <ElTag v-for="{ permission, label } in items" :key="permission.id" size="small" effect="plain">
                          {{ label }}
                        </ElTag>
                      </fieldset>
                    </div>
                  </template>
                  <div class="tag-list permission-preview" role="group" :aria-label="`${role.name}的权限`" tabindex="0">
                    <ElTag v-for="permission in role.permissions.slice(0, 3)" :key="permission.id" size="small" effect="plain">
                      {{ permissionLabel(permission.name) }}
                    </ElTag>
                    <span v-if="role.permissions.length > 3" class="muted">共 {{ role.permissions.length }} 项</span>
                  </div>
                </ElTooltip>
                <span v-else class="muted">未绑定权限</span>
              </td>
              <td role="cell" class="actions-column" data-mobile="actions">
                <div v-if="canEdit(role)" class="row-actions">
                  <ElButton link type="primary" :disabled="loading || busy" @click="open(role)">编辑</ElButton>
                  <ElButton link type="danger" :disabled="loading || busy" @click="remove(role)">删除</ElButton>
                </div>
                <span v-else class="muted">—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
    <ElDialog v-model="dialogOpen" class="responsive-dialog management-dialog" :title="activeRole ? '编辑角色' : '新建角色'" width="min(640px, calc(100vw - 32px))"
      :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
      <ElAlert v-if="dialogError" :title="dialogError" type="error" :closable="false" show-icon class="page-alert" />
      <form @submit.prevent="save">
        <label class="role-field">
          角色名称
          <ElInput v-model="name" maxlength="80" :disabled="busy" />
        </label>
        <h3 class="permission-heading">绑定权限</h3>
        <fieldset v-for="[group, items] in permissionGroups" :key="group" class="permission-group"
          :disabled="busy">
          <legend>{{ group }}</legend>
          <label v-for="{ permission, label } in items" :key="permission.id" class="checkbox-option">
            <input v-model="permissionIds" type="checkbox" :value="permission.id" :disabled="!auth.can(permission.code)" />
            <span>{{ label }}</span>
          </label>
        </fieldset>
        <fieldset v-if="canDelegate" class="permission-group">
          <legend>可分配角色</legend>
          <ElSelect
            v-model="assignableRoleIds"
            class="delegation-select"
            aria-label="可分配角色"
            placeholder="选择可分配的角色"
            no-data-text="暂无普通角色"
            multiple
            filterable
            clearable
            :disabled="busy"
          >
            <ElOption v-for="role in delegationOptions" :key="role.id" :label="role.name" :value="role.id" />
          </ElSelect>
        </fieldset>
      </form>
      <template #footer>
        <ElButton :disabled="busy" @click="dialogOpen = false">取消</ElButton>
        <ElButton type="primary" :disabled="!name.trim()" :loading="busy" @click="save">保存角色</ElButton>
      </template>
    </ElDialog>
  </AppShell>
</template>

<style scoped>
.roles-page { padding-top: 20px; }
.roles-toolbar { justify-content: flex-end; }
.roles-table { min-width: 480px; }
.role-name { overflow-wrap: anywhere; }
.permission-preview { align-items: center; cursor: help; }
.role-permissions {
  width: min(480px, calc(100vw - 48px));
  max-height: min(320px, 50vh);
  overflow: auto;
}
.role-permissions .permission-group {
  display: flex;
  min-inline-size: 0;
}
.role-permissions .permission-group:last-child { margin-bottom: 0; }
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
.delegation-select { grid-column: 1 / -1; width: 100%; }

@media (max-width: 760px) {
  .roles-toolbar .el-button { min-height: 44px; width: 100%; }
  .role-permission-cell { grid-column: 1 / -1; }
  .role-permission-details summary { padding: 12px 0; min-height: 44px; color: #25675a; cursor: pointer; }
  .role-permission-details .permission-group { display: flex; }
  .permission-group { grid-template-columns: minmax(0, 1fr); min-width: 0; }
  .permission-group .checkbox-option { min-height: 44px; white-space: normal; }
  .permission-group .checkbox-option input { width: 18px; height: 18px; flex: none; }
}
</style>
