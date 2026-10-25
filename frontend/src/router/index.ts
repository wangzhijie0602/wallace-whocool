import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '../stores/auth'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { guestOnly: true },
    },
    {
      path: '/register',
      name: 'register',
      component: () => import('../views/RegisterView.vue'),
      meta: { guestOnly: true },
    },
    {
      path: '/',
      name: 'home',
      component: () => import('../views/HomeView.vue'),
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
  // Browser state is only a navigation aid; the server checks every protected request independently.
  try {
    await auth.refresh()
  } catch {
    return to.name === 'login'
      ? true
      : { name: 'login', query: { unavailable: '1' } }
  }
  if (to.meta.requiresAuth && !auth.loggedIn) return { name: 'login' }
  if (typeof to.meta.permission === 'string' && !auth.can(to.meta.permission))
    return { name: 'home' }
  if (to.meta.guestOnly && auth.loggedIn) return { name: 'home' }
  return true
})

export default router
