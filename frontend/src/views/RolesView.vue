<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElMessage, ElTag } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import { administrationApi } from '../api/administration'
import { errorMessage } from '../api/errors'
import { useAuthStore } from '../stores/auth'
import type { Permission, Role } from '../types/auth'

const auth = useAuthStore()
const roles = ref<Role[]>([])
const permissions = ref<Permission[]>([])
const selections = ref<Record<number, number[]>>({})
const loading = ref(false)
const savingId = ref<number | null>(null)
const error = ref('')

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
    selections.value = Object.fromEntries(
      roles.value.map((role) => [
        role.id,
        role.permissions.map((permission) => permission.id),
      ]),
    )
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

async function save(role: Role) {
  savingId.value = role.id
  error.value = ''
  try {
    await administrationApi.updateRolePermissions(
      role.id,
      selections.value[role.id] || [],
    )
    ElMessage.success('角色权限已更新')
    await auth.refresh()
    if (auth.can('roles:read')) await load()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    savingId.value = null
  }
}

onMounted(load)
</script>

<template>
  <AppShell>
    <section class="page-heading">
      <p class="eyebrow">账号与访问</p>
      <h1>权限管理</h1>
      <p class="description">
        按角色分配操作权限，调整将在用户下一次请求时生效。
      </p>
    </section>
    <ElAlert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="page-alert"
    />
    <div class="section-toolbar">
      <span class="muted">{{ roles.length }} 个内置角色</span>
      <ElButton :loading="loading" :disabled="savingId !== null" @click="load">
        刷新
      </ElButton>
    </div>
    <p v-if="loading" class="loading-label" role="status">正在加载角色…</p>
    <section class="role-grid" :aria-busy="loading">
      <article v-for="role in roles" :key="role.id" class="surface role-card">
        <div class="card-heading">
          <h2>{{ role.name }}</h2>
          <ElTag
            :type="role.code !== 'USER' ? 'warning' : 'info'"
            effect="plain"
          >
            {{ role.code !== 'USER' ? '固定权限' : '可配置' }}
          </ElTag>
        </div>
        <p class="description">
          {{
            role.code !== 'USER'
              ? role.code === 'SUPER_ADMIN'
                ? '仅内置 admin 持有，始终拥有全部权限并管理其他管理员。'
                : '管理普通用户；此角色的分配和管理员账号由超级管理员维护。'
              : '新注册用户默认获得此角色。授权将影响所有持有该角色的用户。'
          }}
        </p>
        <fieldset
          class="checkbox-stack"
          :disabled="
            role.code !== 'USER' ||
            !auth.can('roles:write') ||
            loading ||
            savingId !== null
          "
        >
          <legend class="sr-only">{{ role.name }}的操作权限</legend>
          <label
            v-for="permission in permissions"
            :key="permission.id"
            class="checkbox-option"
          >
            <input
              v-model="selections[role.id]"
              type="checkbox"
              :value="permission.id"
            />
            <span>{{ permission.name }}</span>
          </label>
        </fieldset>
        <ElButton
          v-if="role.code === 'USER' && auth.can('roles:write')"
          class="role-save"
          type="primary"
          :loading="savingId === role.id"
          :disabled="loading || savingId !== null"
          @click="save(role)"
        >
          保存权限
        </ElButton>
      </article>
    </section>
  </AppShell>
</template>
