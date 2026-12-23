import { defineConfig } from '@playwright/test'

// 后端随机端口由 mysqlBrowserTest 传入，禁止复用本地已启动的前端和远程 API。
const device = process.env.BROWSER_DEVICE
if (device !== 'desktop' && device !== 'mobile') {
  throw new Error('请从 backend 运行 ./gradlew mysqlBrowserTest')
}
const port = Number(process.env.BROWSER_BACKEND_PORT)
if (!Number.isInteger(port) || port < 1 || port > 65535 || !process.env.BROWSER_WORKBOOK) {
  throw new Error('请从 backend 运行 ./gradlew mysqlBrowserTest')
}
const baseURL = 'http://127.0.0.1:15174'

export default defineConfig({
  testDir: './tests/mysql',
  workers: 1,
  forbidOnly: true,
  timeout: 45000,
  expect: { timeout: 8000 },
  reporter: 'list',
  outputDir: `test-results/mysql/${device}`,
  use: {
    baseURL,
    browserName: 'chromium',
    channel: process.env.PLAYWRIGHT_CHANNEL || undefined,
    actionTimeout: 8000,
    trace: 'off',
  },
  projects: [
    { name: 'desktop', use: { viewport: { width: 1440, height: 900 } } },
    { name: 'mobile', use: { viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true } },
  ],
  webServer: {
    command: 'node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 15174 --strictPort',
    env: { BACKEND_PROXY_TARGET: `http://127.0.0.1:${port}`, VITE_API_BASE_URL: '/api' },
    url: baseURL,
    reuseExistingServer: false,
  },
})
