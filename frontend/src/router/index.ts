import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/schedules',
      name: 'schedules',
      component: () => import('../views/ScheduleView.vue'),
      meta: { requiresAuth: true, fullWidth: true },
    },
    {
      path: '/work-hours',
      name: 'work-hours',
      component: () => import('../views/WorkHoursView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/work-hours/:recordId([a-f0-9-]{36})',
      name: 'work-hours-detail',
      component: () => import('../views/WorkHoursDetailView.vue'),
      meta: { requiresAuth: true, fullWidth: true, standaloneDetail: true },
    },
    {
      path: '/sales',
      name: 'sales',
      component: () => import('../views/SalesView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/marinade',
      name: 'marinade',
      component: () => import('../views/MarinadeView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/marinade/accounts/:accountId(\\d+)/records/:recordId([a-f0-9-]{36})',
      name: 'marinade-detail',
      component: () => import('../views/MarinadeDetailView.vue'),
      meta: { requiresAuth: true, standaloneDetail: true },
    },
    {
      path: '/scrap',
      name: 'scrap',
      component: () => import('../views/ScrapView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/demand',
      name: 'demand',
      component: () => import('../views/DemandView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/catalog',
      name: 'catalog',
      component: () => import('../views/CatalogView.vue'),
      meta: { requiresAuth: true, catalogAdminOnly: true },
    },
    {
      path: '/inventory/accounts/:accountId(\\d+)/ledgers/:ledgerId([a-f0-9-]{36})',
      name: 'inventory-ledger',
      component: () => import('../views/InventoryLedgerView.vue'),
      meta: { requiresAuth: true, fullWidth: true, standaloneDetail: true },
    },
    {
      path: '/inventory',
      name: 'inventory',
      component: () => import('../views/InventoryOverviewView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/manyibao-accounts',
      name: 'manyibao-accounts',
      component: () => import('../views/ManyibaoAccountsView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { guestOnly: true },
    },
    {
      path: '/register',
      redirect: { name: 'login' },
    },
    {
      path: '/',
      name: 'home',
      component: () => import('../views/HomeView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/profile',
      name: 'profile',
      component: () => import('../views/ProfileView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/users',
      name: 'users',
      component: () => import('../views/UsersView.vue'),
      meta: { requiresAuth: true, permission: 'users:read' },
    },
    {
      path: '/roles',
      name: 'roles',
      component: () => import('../views/RolesView.vue'),
      meta: { requiresAuth: true, permission: 'roles:read' },
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  // 只在首次进入应用时等待会话恢复；后端仍独立校验每个业务请求。
  try {
    await auth.restoreSession()
  } catch {
    return to.name === 'login'
      ? true
      : { name: 'login', query: { unavailable: '1' } }
  }
  if (to.meta.requiresAuth && !auth.loggedIn) return { name: 'login' }
  if (to.meta.catalogAdminOnly && !auth.catalogAdmin) return { name: 'home' }
  if (typeof to.meta.permission === 'string' && !auth.can(to.meta.permission))
    return { name: 'home' }
  if (to.meta.guestOnly && auth.loggedIn) return { name: 'home' }
  if (to.meta.requiresAuth && !to.meta.standaloneDetail)
    void useManyibaoStore().initialize(to.params.accountId ?? to.query.accountId)
  return true
})

async function refreshRouteAccess() {
  const auth = useAuthStore()
  try {
    await auth.refresh()
    // 检查当前页面，而不是发起查询时的旧目标，避免连续点击后跳回旧页面。
    const current = router.currentRoute.value
    if (!current.meta.requiresAuth) return
    if (!auth.loggedIn) {
      await router.replace({ name: 'login' })
    } else if (
      (current.meta.catalogAdminOnly && !auth.catalogAdmin) ||
      (typeof current.meta.permission === 'string' && !auth.can(current.meta.permission))
    ) {
      await router.replace({ name: 'home' })
    }
  } catch {
    // 网络或服务异常由会话提示展示，不能把它误判为用户已经退出登录。
  }
}

router.afterEach((to, from, failure) => {
  if (failure || !to.meta.requiresAuth || from.matched.length === 0) return
  // 页面先完成切换，再后台校验权限；账号失效或权限撤销仍会移出受限页面。
  void refreshRouteAccess()
})

export default router
