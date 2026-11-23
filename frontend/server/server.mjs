import { createServer } from 'node:http'
import { existsSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { performance } from 'node:perf_hooks'
import { createProxyMiddleware } from 'http-proxy-middleware'
import sirv from 'sirv'
import { createLogger } from './logging.mjs'

const logger = createLogger()
const port = Number(process.env.FRONTEND_PORT || 3000)
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('FRONTEND_PORT 必须为 1 到 65535 之间的整数')
const host = process.env.FRONTEND_HOST || '0.0.0.0'
const directory = resolve(process.env.FRONTEND_DIST_DIR || fileURLToPath(new URL('./dist', import.meta.url)))
if (!existsSync(resolve(directory, 'index.html'))) throw new Error('缺少前端 dist/index.html，请先执行生产构建')
const backend = URL.parse(process.env.BACKEND_URL || 'http://127.0.0.1:8080')
if (!backend || !['http:', 'https:'].includes(backend.protocol) || backend.username || backend.password || backend.search || backend.hash || backend.pathname !== '/') {
  throw new Error('BACKEND_URL 必须为 HTTP 或 HTTPS 源地址，不能包含凭据、路径、查询参数或片段')
}

function send(res, status, message) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(JSON.stringify({ message }))
}

const proxy = createProxyMiddleware({
  target: backend.origin,
  changeOrigin: false,
  xfwd: true,
  pathRewrite: path => path.replace(/^\/api(?=\/|\?|$)/, '') || '/',
  proxyTimeout: 300000,
  timeout: 300000,
  on: {
    error(error, _req, res) {
      logger.log('error', 'backend_proxy_failed', { message: '请求后端服务失败', code: error.code || 'PROXY_ERROR' })
      if (!res.headersSent) send(res, 502, '后端服务暂时不可用')
      else res.destroy()
    },
  },
})

const assets = sirv(directory, {
  single: true,
  etag: true,
  dotfiles: false,
  ignores: [/^\/api(?:\/|$)/, /(?:^|\/)\./],
  setHeaders(res, pathname) {
    res.setHeader('X-Content-Type-Options', 'nosniff')
    res.setHeader('Cache-Control', pathname.startsWith('/assets/') ? 'public, max-age=31536000, immutable' : 'no-cache')
  },
})

const server = createServer({ requestTimeout: 300000 }, (req, res) => {
  const path = (req.url || '/').split('?')[0]
  const start = performance.now()
  res.on('finish', () => {
    if (path === '/healthz') return
    const level = res.statusCode >= 500 ? 'error' : res.statusCode >= 400 ? 'warn' : 'info'
    // 只记录路径与状态，不写查询参数、请求头、请求体或 Cookie。
    logger.log(level, 'http_request', { method: req.method, path, status: res.statusCode, duration_ms: Math.round((performance.now() - start) * 100) / 100 })
  })
  if (path === '/healthz' && ['GET', 'HEAD'].includes(req.method)) {
    send(res, 200, 'ok')
  } else if (path === '/api' || path.startsWith('/api/')) {
    Promise.resolve(proxy(req, res, () => send(res, 404, '未找到请求的资源'))).catch(error => {
      logger.log('error', 'backend_proxy_failed', { message: '请求后端服务失败', code: error.code || 'PROXY_ERROR' })
      if (!res.headersSent) send(res, 502, '后端服务暂时不可用')
      else res.destroy()
    })
  } else if (!['GET', 'HEAD'].includes(req.method)) {
    res.setHeader('Allow', 'GET, HEAD')
    send(res, 405, '此接口不支持该请求方法')
  } else {
    // 拒绝无效字节区间，避免静态库在发送响应头后创建非法文件流。
    if (req.headers.range) {
      const range = /^bytes=(\d*)-(\d*)$/.exec(req.headers.range)
      if (!range || (!range[1] && !range[2]) || range.slice(1).some(value => value && !Number.isSafeInteger(Number(value))) || (range[1] && range[2] && Number(range[1]) > Number(range[2]))) {
        send(res, 416, '请求的字节范围无效')
        return
      }
      // 对后缀范围返回完整资源（HTTP 允许忽略 Range）。
      if (!range[1]) delete req.headers.range
    }
    try {
      assets(req, res, () => send(res, 404, '未找到请求的资源'))
    } catch (error) {
      const invalidRequest = error instanceof URIError || error.code === 'ERR_OUT_OF_RANGE'
      logger.log(invalidRequest ? 'warn' : 'error', 'static_request_failed', {
        message: '处理静态文件请求失败',
        code: error.code || error.name,
      })
      if (!res.headersSent) send(res, invalidRequest ? 400 : 500, invalidRequest ? '请求格式无效' : '静态文件服务暂时不可用')
      else res.destroy()
    }
  }
})

server.on('error', error => {
  logger.log('fatal', 'server_error', { message: '前端服务运行失败', code: error.code })
  logger.close().finally(() => process.exit(1))
})
server.listen(port, host, () => {
  logger.log('info', 'server_started', { host, port })
  logger.log('debug', 'server_configuration', { backend: backend.origin, directory })
})

let stopping = false
function shutdown() {
  if (stopping) return
  stopping = true
  const timeout = setTimeout(() => process.exit(1), 25000)
  timeout.unref()
  server.close(async () => {
    logger.log('info', 'server_stopped')
    await logger.close()
    clearTimeout(timeout)
    process.exit(0)
  })
}

for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, shutdown)
// 由父进程通过 IPC 托管时，通道关闭也需要完整关闭服务并刷写日志。
if (process.connected) process.once('disconnect', shutdown)
