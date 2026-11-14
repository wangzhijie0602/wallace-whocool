import { createRouter, createWebHistory } from 'vue-router'
import type { RouteMeta } from 'vue-router'
import { nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { useManyibaoStore } from '../stores/manyibao'
import { userManagementPermission } from '../utils/roles'

export function canAccessRoute(meta: RouteMeta) {
  const auth = useAuthStore()
  return (!meta.superAdminOnly || !!auth.user?.superAdmin) &&
    (typeof meta.permission !== 'string' || auth.can(meta.permission))
}

function permissionDenied(meta: RouteMeta) {
  ElMessage.warning(`你没有访问「${meta.permissionLabel}」的权限，已返回首页。`)
  return { name: 'home' }
}

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/schedules',
      name: 'schedules',
      component: () => import('../views/ScheduleView.vue'),
      meta: { requiresAuth: true, permission: 'schedules:access', permissionLabel: '排班', fullWidth: true },
    },
    {
      path: '/work-hours',
      name: 'work-hours',
      component: () => import('../views/WorkHoursView.vue'),
      meta: { requiresAuth: true, permission: 'work-hours:access', permissionLabel: '工时' },
    },
    {
      path: '/work-hours/:recordId([a-f0-9-]{36})',
      name: 'work-hours-detail',
      component: () => import('../views/WorkHoursDetailView.vue'),
      meta: { requiresAuth: true, permission: 'work-hours:access', permissionLabel: '工时', fullWidth: true, standaloneDetail: true },
    },
    {
      path: '/sales',
      name: 'sales',
      component: () => import('../views/SalesView.vue'),
      meta: { requiresAuth: true, permission: 'sales:access', permissionLabel: '销售' },
    },
    {
      path: '/marinade',
      name: 'marinade',
      component: () => import('../views/MarinadeView.vue'),
      meta: { requiresAuth: true, permission: 'marinade:access', permissionLabel: '腌制' },
    },
    {
      path: '/marinade/accounts/:accountId(\\d+)/records/:recordId([a-f0-9-]{36})',
      name: 'marinade-detail',
      component: () => import('../views/MarinadeDetailView.vue'),
      meta: { requiresAuth: true, permission: 'marinade:access', permissionLabel: '腌制', standaloneDetail: true },
    },
    {
      path: '/scrap',
      name: 'scrap',
      component: () => import('../views/ScrapView.vue'),
      meta: { requiresAuth: true, permission: 'scrap:access', permissionLabel: '报废' },
    },
    {
      path: '/demand',
      name: 'demand',
      component: () => import('../views/DemandView.vue'),
      meta: { requiresAuth: true, permission: 'demand:access', permissionLabel: '要货' },
    },
    {
      path: '/catalog',
      name: 'catalog',
      component: () => import('../views/CatalogView.vue'),
      meta: { requiresAuth: true, permission: 'catalog:manage', permissionLabel: '货物资料' },
    },
    {
      path: '/inventory/accounts/:accountId(\\d+)/ledgers/:ledgerId([a-f0-9-]{36})',
      name: 'inventory-ledger',
      component: () => import('../views/InventoryLedgerView.vue'),
      meta: { requiresAuth: true, permission: 'inventory:access', permissionLabel: '盘点', fullWidth: true, standaloneDetail: true },
    },
    {
      path: '/inventory',
      name: 'inventory',
      component: () => import('../views/InventoryOverviewView.vue'),
      meta: { requiresAuth: true, permission: 'inventory:access', permissionLabel: '盘点' },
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
      meta: { requiresAuth: true, permission: userManagementPermission, permissionLabel: '用户管理' },
    },
    {
      path: '/roles',
      name: 'roles',
      component: () => import('../views/RolesView.vue'),
      meta: { requiresAuth: true, superAdminOnly: true, permissionLabel: '角色管理' },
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
  if (!canAccessRoute(to.meta)) return permissionDenied(to.meta)
  if (to.meta.guestOnly && auth.loggedIn) return { name: 'home' }
  if (to.meta.requiresAuth && !to.meta.standaloneDetail)
    void useManyibaoStore().initialize(to.params.accountId ?? to.query.accountId)
  return true
})

export async function refreshRouteAccess() {
  const auth = useAuthStore()
  try {
    await auth.refresh()
    // 检查当前页面，而不是发起查询时的旧目标，避免连续点击后跳回旧页面。
    const current = router.currentRoute.value
    if (!current.meta.requiresAuth) return
    if (!auth.loggedIn) {
      await nextTick()
      await router.replace({ name: 'login' })
    } else if (!canAccessRoute(current.meta)) {
      await nextTick()
      if (router.currentRoute.value === current)
        await router.replace(permissionDenied(current.meta))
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

window.addEventListener('auth:forbidden', () => void refreshRouteAccess())

export default router
