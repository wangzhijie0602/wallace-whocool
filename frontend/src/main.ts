import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'element-plus/dist/index.css'
import './styles/main.css'
import './styles/operations-mobile.css'
import App from './App.vue'
import router from './router'
import { useAuthStore } from './stores/auth'

const pinia = createPinia()
const app = createApp(App).use(pinia)
window.addEventListener('auth:expired', () => {
  useAuthStore(pinia).clear()
  if (router.currentRoute.value.meta.requiresAuth)
    void router.replace({ name: 'login' })
})
app.use(router).mount('#app')
