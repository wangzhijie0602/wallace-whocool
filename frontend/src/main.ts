import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'element-plus/dist/index.css'
import './styles/main.css'
import './styles/operations-mobile.css'
import App from './App.vue'
import router, { refreshRouteAccess } from './router'

const pinia = createPinia()
const app = createApp(App).use(pinia)
// 旧请求可能在重新登录后才返回 401，按当前会话复核再决定是否跳转。
window.addEventListener('auth:expired', () => void refreshRouteAccess())
window.addEventListener('auth:forbidden', () => void refreshRouteAccess())
app.use(router).mount('#app')
