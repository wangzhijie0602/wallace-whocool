import { expect, test } from '@playwright/test'

test('取消写请求时同时取消前置 CSRF 请求', async ({ page }) => {
  await page.route('**/api/auth/me', route => route.fulfill({ status: 401 }))
  let releaseCsrf!: () => void
  const csrfPending = new Promise<void>(resolve => {
    releaseCsrf = resolve
  })
  await page.route('**/api/auth/csrf', async route => {
    await csrfPending
    await route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'test-token' } }).catch(() => {
      // 浏览器可能已取消这次请求。
    })
  })
  let wasWritten = false
  await page.route('**/api/test/write', route => {
    wasWritten = true
    return route.fulfill({ status: 204 })
  })
  await page.goto('/login')

  const csrfStarted = page.waitForRequest('**/api/auth/csrf')
  const writeResult = page.evaluate(async () => {
    const moduleUrl = new URL('/src/api/http.ts', location.href).href
    const { http } = await import(moduleUrl)
    const controller = new AbortController()
    window.addEventListener('test:cancel-write', () => controller.abort(), { once: true })
    try {
      await http.post('/test/write', {}, { signal: controller.signal })
      return 'completed'
    } catch (error: unknown) {
      return error instanceof Error && 'code' in error ? error.code : 'unknown'
    }
  })
  try {
    const csrfRequest = await csrfStarted
    const csrfCancelled = page.waitForEvent('requestfailed', {
      predicate: request => request === csrfRequest,
      timeout: 5000,
    })
    await page.evaluate(() => window.dispatchEvent(new Event('test:cancel-write')))
    await csrfCancelled
    expect(await writeResult).toBe('ERR_CANCELED')
    expect(wasWritten).toBe(false)
  } finally {
    releaseCsrf()
  }
})

test('收到业务 401 后复核当前会话再决定是否退出', async ({ page }) => {
  let currentSession = true
  await page.route('**/api/auth/me', route => route.fulfill(currentSession
    ? { json: { id: 5, username: 'review-user', roles: [], permissions: [], enabled: true } }
    : { status: 401 }))
  await page.route('**/api/manyibao-accounts?*', route => route.fulfill({ json: { items: [], total: 0 } }))
  await page.route(url => url.pathname.startsWith('/api/background-tasks'), route =>
    route.request().url().endsWith('/events') ? route.fulfill({ status: 204 }) : route.fulfill({ json: [] }),
  )
  await page.route('**/api/test/session', route => route.fulfill({ status: 401 }))
  await page.goto('/')
  await expect(page.getByRole('navigation', { name: '主导航' })).toBeVisible()

  const requestFromOldSession = () => page.evaluate(async () => {
    const moduleUrl = new URL('/src/api/http.ts', location.href).href
    const { http } = await import(moduleUrl)
    return http.get('/test/session').catch((error: { response: { status: number } }) => error.response.status)
  })

  const validSession = page.waitForResponse('**/api/auth/me')
  expect(await requestFromOldSession()).toBe(401)
  expect((await validSession).status()).toBe(200)
  await expect(page).toHaveURL(/\/$/)

  currentSession = false
  expect(await requestFromOldSession()).toBe(401)
  await expect(page).toHaveURL(/\/login$/)
})
