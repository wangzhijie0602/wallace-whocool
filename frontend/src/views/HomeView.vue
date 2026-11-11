<script setup lang="ts">
import { RouterLink, useRouter } from 'vue-router'
import { ElTag } from 'element-plus'
import AppShell from '../layouts/AppShell.vue'
import { useAuthStore } from '../stores/auth'
import { canAccessRoute } from '../router'
import { roleName } from '../utils/roles'

const auth = useAuthStore()
const router = useRouter()
const canOpen = (path: string) => canAccessRoute(router.resolve(path).meta)
</script>

<template>
  <AppShell>
    <section class="page-heading">
      <p class="eyebrow">工作空间</p>
      <h1>你好，{{ auth.user?.displayName }}。</h1>
      <p class="description">欢迎回来。你的账号已准备就绪。</p>
    </section>
    <section class="overview-grid">
      <RouterLink v-if="canOpen('/inventory')" class="surface action-card" to="/inventory">
        <span class="card-number">盘点工作区</span>
        <h2>盘点与台账</h2>
        <p class="description">按满意堡账号获取盘点单，在线填写和计算台账。</p>
        <span class="text-link">进入盘点工作区 →</span>
      </RouterLink>
      <RouterLink v-if="canOpen('/demand')" class="surface action-card" to="/demand">
        <span class="card-number">要货工作区</span>
        <h2>要货货单</h2>
        <p class="description">实时获取配送货单，按类型筛选和多选。</p>
        <span class="text-link">进入要货工作区 →</span>
      </RouterLink>
      <RouterLink v-if="canOpen('/scrap')" class="surface action-card" to="/scrap">
        <span class="card-number">报废工作区</span>
        <h2>报废单据</h2>
        <p class="description">按满意堡账号获取报废单，查看明细与品类汇总。</p>
        <span class="text-link">进入报废工作区 →</span>
      </RouterLink>
      <RouterLink v-if="canOpen('/sales')" class="surface action-card" to="/sales">
        <span class="card-number">门店经营</span>
        <h2>销售</h2>
        <p class="description">选择日期范围，实时获取菜品销量。</p>
        <span class="text-link">查看销售 →</span>
      </RouterLink>
      <RouterLink v-if="canOpen('/marinade')" class="surface action-card" to="/marinade">
        <span class="card-number">门店经营</span>
        <h2>腌制消耗</h2>
        <p class="description">按每日销量和配方计算半成品用量。</p>
        <span class="text-link">查看腌制消耗 →</span>
      </RouterLink>
      <RouterLink v-if="canOpen('/work-hours')" class="surface action-card" to="/work-hours">
        <span class="card-number">考勤工作区</span>
        <h2>工时计算</h2>
        <p class="description">上传考勤 Excel，计算工时、补贴并保存到我的工时。</p>
        <span class="text-link">进入工时工作区 →</span>
      </RouterLink>
      <RouterLink v-if="canOpen('/schedules')" class="surface action-card" to="/schedules">
        <span class="card-number">员工工作安排</span>
        <h2>排班管理</h2>
        <p class="description">创建排班表，维护员工与班次，按日期安排工作和休息。</p>
        <span class="text-link">进入排班工作区 →</span>
      </RouterLink>
      <RouterLink class="surface action-card" to="/manyibao-accounts">
        <span class="card-number">我的业务</span>
        <h2>满意堡账号</h2>
        <p class="description">管理自己的满意堡账号、密码与备注。</p>
        <span class="text-link">管理满意堡账号 →</span>
      </RouterLink>
      <article class="surface account-summary">
        <p class="eyebrow">我的账号</p>
        <h2>{{ auth.user?.displayName }}</h2>
        <p class="description">{{ auth.user?.email || auth.user?.username }}</p>
        <div class="tag-list">
          <ElTag v-for="role in auth.user?.roles" :key="role" effect="plain">
            {{ auth.user && roleName(auth.user, role) }}
          </ElTag>
          <ElTag type="success" effect="plain">账号正常</ElTag>
        </div>
        <RouterLink class="text-link" to="/profile">管理我的账号 →</RouterLink>
      </article>
      <RouterLink
        v-if="canOpen('/users')"
        class="surface action-card"
        to="/users"
      >
        <span class="card-number">01</span>
        <h2>用户管理</h2>
        <p class="description">查看用户，管理账号状态和角色。</p>
        <span class="text-link">进入用户管理 →</span>
      </RouterLink>
      <RouterLink
        v-if="canOpen('/roles')"
        class="surface action-card"
        to="/roles"
      >
        <span class="card-number">02</span>
        <h2>权限管理</h2>
        <p class="description">查看角色，分配可以执行的操作。</p>
        <span class="text-link">进入权限管理 →</span>
      </RouterLink>
    </section>
  </AppShell>
</template>
