import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import vue from '@vitejs/plugin-vue'
import { defineConfig, loadEnv } from 'vite'

const projectDirectory = fileURLToPath(new URL('.', import.meta.url))
const projectVersion = readFileSync(new URL('../VERSION', import.meta.url), 'utf8').trim()

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, projectDirectory, '')

  return {
    plugins: [vue()],
    define: {
      __APP_VERSION__: JSON.stringify(projectVersion),
    },
    server: {
      port: 5173,
      strictPort: true,
      proxy: {
        '/api': {
          target: env.BACKEND_PROXY_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/api(?=\/|$)/, ''),
        },
      },
    },
  }
})
