import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { createServer } from 'node:http'
import { mkdtemp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { gunzipSync } from 'node:zlib'
import test from 'node:test'

const script = fileURLToPath(new URL('./server.mjs', import.meta.url))

async function start(t, env = {}) {
  const directory = await mkdtemp(join(tmpdir(), 'whocool-server-'))
  const dist = join(directory, 'dist')
  const logs = join(directory, 'logs')
  await mkdir(join(dist, 'assets'), { recursive: true })
  await writeFile(join(dist, 'index.html'), '<html><div id="app">production-spa</div></html>')
  await writeFile(join(dist, 'assets/app-123.js'), 'const productionAsset = true;')
  await writeFile(join(directory, 'secret.txt'), 'must-never-be-served')
  const reservation = createServer()
  reservation.listen(0, '127.0.0.1')
  await once(reservation, 'listening')
  const port = reservation.address().port
  await new Promise(resolve => reservation.close(resolve))
  const child = spawn(process.execPath, [script], {
    env: { ...process.env, FRONTEND_HOST: '127.0.0.1', FRONTEND_PORT: String(port), FRONTEND_DIST_DIR: dist, FRONTEND_LOG_DIR: logs, FRONTEND_LOG_LEVEL: 'info', BACKEND_URL: 'http://127.0.0.1:1', ...env },
    stdio: ['ignore', 'ignore', 'pipe', 'ipc'],
  })
  let stderr = ''
  child.stderr.on('data', chunk => { stderr += chunk })
  const stopped = once(child, 'exit')
  let closing
  function stop() {
    closing ||= (async () => {
      if (child.exitCode === null && child.signalCode === null) {
        // Windows 的 child.kill 会直接结束进程，无法验证日志刷写。
        if (process.platform === 'win32') {
          if (child.connected) child.disconnect()
        } else {
          child.kill('SIGTERM')
        }
      }
      const force = setTimeout(() => child.kill('SIGKILL'), 5000)
      try {
        const [code] = await stopped
        assert.equal(code, 0, stderr)
      } finally {
        clearTimeout(force)
      }
    })()
    return closing
  }
  t.after(async () => {
    try {
      await stop()
    } finally {
      await rm(directory, { recursive: true, force: true })
    }
  })
  const url = `http://127.0.0.1:${port}`
  const deadline = Date.now() + 5000
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error(`测试服务已退出：${stderr}`)
    try {
      const response = await fetch(`${url}/healthz`)
      if (response.ok) return { url, logs, stop }
    } catch { /* wait until the listener is ready */ }
    await new Promise(resolve => setTimeout(resolve, 25))
  }
  throw new Error(`等待测试服务就绪超时：${stderr}`)
}

async function entries(directory) {
  const files = await readdir(directory)
  const result = []
  for (const name of files) {
    if (!name.endsWith('.log') && !name.endsWith('.log.gz')) continue
    const data = await readFile(join(directory, name))
    const text = name.endsWith('.gz') ? gunzipSync(data).toString() : data.toString()
    for (const line of text.split('\n').filter(Boolean)) result.push(JSON.parse(line))
  }
  return result
}

test('serves the production SPA, caches hashed assets, handles HEAD/ETag and rejects missing or private files', { timeout: 15000 }, async t => {
  const app = await start(t)
  for (const path of ['/', '/login', '/work-hours/42?password=never-log-this']) {
    const response = await fetch(app.url + path)
    assert.equal(response.status, 200)
    assert.match(await response.text(), /production-spa/)
    assert.equal(response.headers.get('cache-control'), 'no-cache')
  }
  const asset = await fetch(`${app.url}/assets/app-123.js`)
  assert.equal(asset.status, 200)
  assert.match(asset.headers.get('cache-control'), /immutable/)
  assert.match(asset.headers.get('content-type'), /javascript/)
  assert.equal((await fetch(`${app.url}/assets/app-123.js`, { headers: { 'If-None-Match': asset.headers.get('etag') } })).status, 304)
  const head = await fetch(`${app.url}/login`, { method: 'HEAD' })
  assert.equal(head.status, 200)
  assert.equal(await head.text(), '')
  for (const path of ['/assets/missing.js', '/.env', '/%2e%2e%2fsecret.txt']) {
    const response = await fetch(app.url + path)
    assert.equal(response.status, 404, path)
    assert.deepEqual(await response.json(), { message: '未找到请求的资源' })
  }
  const post = await fetch(`${app.url}/login`, { method: 'POST' })
  assert.equal(post.status, 405)
  assert.equal(post.headers.get('allow'), 'GET, HEAD')
  assert.deepEqual(await post.json(), { message: '此接口不支持该请求方法' })
  const invalidRange = await fetch(`${app.url}/assets/app-123.js`, { headers: { Range: 'bytes=5-2' } })
  assert.equal(invalidRange.status, 416)
  assert.deepEqual(await invalidRange.json(), { message: '请求的字节范围无效' })
  assert.equal((await fetch(`${app.url}/healthz`)).status, 200)
  await app.stop()
  const logs = await entries(app.logs)
  assert(logs.some(entry => entry.level === 'info' && entry.path === '/login'))
  assert(logs.some(entry => entry.event === 'server_stopped'))
  assert(logs.some(entry => entry.level === 'warn' && entry.status === 404))
  assert(!logs.some(entry => entry.path === '/healthz'))
  assert(!JSON.stringify(logs).includes('never-log-this'))
})

test('proxies /api with query, body, session cookie and CSRF header intact', { timeout: 15000 }, async t => {
  const backend = createServer(async (req, res) => {
    let body = ''
    for await (const chunk of req) body += chunk
    res.writeHead(201, { 'Content-Type': 'application/json', 'Set-Cookie': 'WALLACE_SESSION=renewed; Path=/; HttpOnly' })
    res.end(JSON.stringify({ url: req.url, method: req.method, body, cookie: req.headers.cookie, csrf: req.headers['x-csrf-token'], proto: req.headers['x-forwarded-proto'] }))
  })
  backend.listen(0, '127.0.0.1')
  await once(backend, 'listening')
  t.after(() => { backend.closeAllConnections(); return new Promise(resolve => backend.close(resolve)) })
  const app = await start(t, { BACKEND_URL: `http://127.0.0.1:${backend.address().port}` })
  const payload = '{"password":"never-log-body"}'
  const response = await fetch(`${app.url}/api/auth/login?secret=never-log-query`, {
    method: 'POST', body: payload,
    headers: { 'Content-Type': 'application/json', Cookie: 'WALLACE_SESSION=never-log-cookie', 'X-CSRF-TOKEN': 'never-log-token', 'X-Forwarded-Proto': 'https' },
  })
  assert.equal(response.status, 201)
  assert.match(response.headers.get('set-cookie'), /WALLACE_SESSION=renewed/)
  const data = await response.json()
  assert.equal(data.url, '/auth/login?secret=never-log-query')
  assert.equal(data.method, 'POST')
  assert.equal(data.body, payload)
  assert.equal(data.cookie, 'WALLACE_SESSION=never-log-cookie')
  assert.equal(data.csrf, 'never-log-token')
  assert.match(data.proto, /^https/)
  assert.equal((await (await fetch(`${app.url}/api`)).json()).url, '/')
  await app.stop()
  assert(!JSON.stringify(await entries(app.logs)).includes('never-log-'))
})

test('reports unavailable backends as 502 and filters successful requests at warn/error/off levels', { timeout: 20000 }, async t => {
  for (const level of ['debug', 'WARN', 'error', 'off']) {
    const app = await start(t, { FRONTEND_LOG_LEVEL: level })
    assert.equal((await fetch(`${app.url}/login`)).status, 200)
    assert.equal((await fetch(`${app.url}/assets/missing.js`)).status, 404)
    const response = await fetch(`${app.url}/api/auth/me?password=never-log-this`)
    assert.equal(response.status, 502)
    assert.match((await response.json()).message, /后端/)
    await app.stop()
    const logs = await entries(app.logs)
    assert(!JSON.stringify(logs).includes('never-log-this'))
    if (level === 'off') assert.equal(logs.length, 0)
    else {
      assert(logs.some(entry => entry.level === 'error' && entry.event === 'backend_proxy_failed'))
      assert.equal(logs.some(entry => entry.event === 'server_configuration'), level === 'debug')
      assert.equal(logs.some(entry => entry.path === '/login'), level === 'debug')
      assert.equal(logs.some(entry => entry.status === 404), level !== 'error')
    }
  }
})

test('rotates, compresses and limits frontend log archives', { timeout: 15000 }, async t => {
  const app = await start(t, { FRONTEND_LOG_MAX_SIZE: '1K', FRONTEND_LOG_MAX_FILES: '2', FRONTEND_LOG_TOTAL_SIZE_CAP: '1M' })
  for (let index = 0; index < 80; index++) await fetch(`${app.url}/login`)
  await app.stop()
  const archives = (await readdir(app.logs)).filter(name => name.endsWith('.gz'))
  assert(archives.length > 0 && archives.length <= 2)
  assert((await entries(app.logs)).some(entry => entry.event === 'http_request'))
})
