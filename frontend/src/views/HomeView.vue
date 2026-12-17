<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import AppShell from '../layouts/AppShell.vue'
import { canAccessRoute } from '../router'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'

const router = useRouter()
const auth = useAuthStore()
const stores = useManyibaoStore()
const groups = [
  {
    label: '店铺运营',
    items: [
      { label: '盘点与台账', name: 'inventory', icon: 'M9 5H6a2 2 0 0 0-2 2v13a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1V7a2 2 0 0 0-2-2h-3M9 3h6v4H9zM8 12h8M8 16h8' },
      { label: '要货', name: 'demand', icon: 'M12 22 3 17V7l9-5 9 5v10l-9 5Zm0 0V12M3 7l9 5 9-5M7.5 4.5l9 5' },
      { label: '报废', name: 'scrap', icon: 'M4 7h16M6 7l1 13h10l1-13M9 7V4h6v3m-5 4v5m4-5v5' },
      { label: '销售', name: 'sales', icon: 'M4 4v16h16M9 16v-4m5 4V8m5 8V5' },
    ],
  },
  {
    label: '日常运营',
    items: [
      { label: '腌制消耗', name: 'marinade', icon: 'M4 11h16v5a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4v-5Zm0 2H2m18 0h2M7 8h10m-7 0V5h4v3' },
      { label: '工时计算', name: 'work-hours', icon: 'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0ZM12 6v6l4 2' },
      { label: '排班管理', name: 'schedules', icon: 'M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Zm3-2v4m8-4v4M3 10h18M8 14h.01m4 0h.01m4 0h.01M8 17h.01m4 0h.01' },
    ],
  },
  {
    label: '网站管理',
    items: [
      { label: '用户管理', name: 'users', icon: 'M15 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2m18 0v-2a4 4 0 0 0-3-4m-4-7a4 4 0 1 1-8 0 4 4 0 0 1 8 0Zm3-4a4 4 0 0 1 0 8' },
      { label: '角色管理', name: 'roles', icon: 'M12 22s7-3 7-9V6l-7-3-7 3v7c0 6 7 9 7 9Zm-3-10 2 2 4-4' },
      { label: 'AI 调用设置', name: 'ai-settings', icon: 'M4 6h8m4 0h4M4 12h3m4 0h9M4 18h9m4 0h3M14 4a2 2 0 1 0 0 4 2 2 0 1 0 0-4M9 10a2 2 0 1 0 0 4 2 2 0 1 0 0-4M15 16a2 2 0 1 0 0 4 2 2 0 1 0 0-4' },
      { label: '货物资料', name: 'catalog', icon: 'M3 4h18v5H3zM5 9v11h14V9m-9 4h4' },
    ],
  },
]

const visibleGroups = computed(() => groups.map(group => ({
  ...group,
  items: group.items.filter(item => canAccessRoute(router.resolve({ name: item.name }).meta)),
})).filter(group => group.items.length > 0))

</script>

<template>
  <AppShell>
    <section class="home-directory" aria-labelledby="home-title">
      <h1 id="home-title">门店工作台</h1>
      <div v-if="visibleGroups.length" class="directory-groups">
        <section v-for="group in visibleGroups" :key="group.label" class="directory-group">
          <h2>{{ group.label }}</h2>
          <ul class="directory-links">
            <li v-for="item in group.items" :key="item.name">
              <RouterLink :to="{ name: item.name }" class="directory-link">
                <svg class="feature-icon" viewBox="0 0 24 24" aria-hidden="true"><path :d="item.icon" /></svg>
                <span>{{ item.label }}</span>
                <svg class="link-arrow" viewBox="0 0 24 24" aria-hidden="true"><path d="M7 17 17 7M8 7h9v9" /></svg>
              </RouterLink>
            </li>
          </ul>
        </section>
      </div>
      <nav class="account-links" aria-label="账号快捷入口">
        <button type="button" aria-haspopup="dialog" @click="stores.managerOpen = true">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 9l2-5h14l2 5v2a2 2 0 0 1-4 0 2 2 0 0 1-4 0 2 2 0 0 1-4 0 2 2 0 0 1-4 0M5 13v7h14v-7m-9 7v-4h4v4" /></svg>
          <span>满意堡账号</span>
        </button>
        <RouterLink :to="{ name: 'profile' }">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0Zm4 13v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" /></svg>
          <span>个人主页</span>
        </RouterLink>
      </nav>
      <button v-if="auth.user?.superAdmin === true" type="button" role="switch" class="debug-setting"
        :aria-checked="auth.showDebugInfo" @click="auth.setShowDebugInfo(!auth.showDebugInfo)">
        显示调试信息 <span class="debug-indicator" aria-hidden="true"></span>
      </button>
    </section>
  </AppShell>
</template>

<style scoped>
.home-directory {
  --directory-border: #dce6dd;
  --directory-muted: #556d62;
  padding: 24px 10px 0;
}

.home-directory h1 {
  font-size: clamp(23px, 3vw, 27px);
  line-height: 1.55;
}

.directory-groups {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
  gap: 24px 32px;
  margin-block-start: 22px;
}

.directory-group {
  min-width: 0;
}

.directory-group h2 {
  margin-block-end: 8px;
  color: var(--directory-muted);
  font-size: 14px;
  font-weight: 500;
}

.directory-links {
  margin: 0;
  padding: 0;
  border-block-start: 1px solid var(--directory-border);
  list-style: none;
}

.directory-links li {
  border-block-end: 1px solid var(--directory-border);
}

.directory-link {
  display: flex;
  min-height: 44px;
  align-items: center;
  gap: 10px;
  padding-block: 11px;
  font-size: 14px;
  font-weight: 500;
}

.home-directory svg {
  width: 16px;
  height: 16px;
  flex: none;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.feature-icon {
  color: var(--el-color-primary);
}

.link-arrow {
  margin-inline-start: auto;
  color: var(--directory-muted);
}

.account-links {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 20px;
  margin-block-start: 16px;
  color: var(--directory-muted);
  font-size: 14px;
}

.account-links :is(a, button) {
  display: inline-flex;
  min-height: 44px;
  align-items: center;
  gap: 6px;
}

.account-links button {
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  cursor: pointer;
}

.debug-setting {
  display: flex;
  min-height: 44px;
  align-items: center;
  gap: 12px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--directory-muted);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}

.debug-indicator {
  display: flex;
  align-items: center;
  width: 40px;
  height: 22px;
  padding: 3px;
  border-radius: 11px;
  background: #65766c;
}

.debug-indicator::before {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: #fff;
  content: '';
}

.debug-setting[aria-checked='true'] .debug-indicator {
  justify-content: flex-end;
  background: var(--el-color-primary);
}

.directory-link:hover,
.directory-link:focus-visible {
  color: var(--el-color-primary);
  background: #e7f0e8;
}

.account-links :is(a, button):is(:hover, :focus-visible),
.directory-link:is(:hover, :focus-visible) .link-arrow {
  color: var(--el-color-primary);
}

.home-directory :is(a, button):focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}

@media (max-width: 760px) {
  .home-directory {
    padding: 16px 0 0;
  }

  .directory-groups {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
    margin-block-start: 16px;
  }

  .directory-group h2 {
    margin-block-end: 6px;
  }

  .directory-links {
    overflow: hidden;
    border: 1px solid var(--directory-border);
    border-radius: 10px;
    background: #fff;
  }

  .directory-links li:last-child {
    border-block-end: 0;
  }

  .directory-link {
    min-height: 46px;
    padding: 8px 12px;
    font-size: 15px;
  }

  .directory-link:focus-visible {
    outline-offset: -2px;
  }

  .account-links {
    margin-block-start: 12px;
  }
}
</style>
