import { mkdirSync } from 'node:fs'
import { createStream } from 'rotating-file-stream'

const levels = { trace: 10, debug: 20, info: 30, warn: 40, error: 50, fatal: 60, off: Infinity }

export function createLogger(env = process.env) {
  const level = (env.FRONTEND_LOG_LEVEL || 'info').toLowerCase()
  if (!Object.hasOwn(levels, level)) throw new Error('FRONTEND_LOG_LEVEL 日志级别无效')
  const size = env.FRONTEND_LOG_MAX_SIZE || '20M'
  const totalSize = env.FRONTEND_LOG_TOTAL_SIZE_CAP || '1G'
  const maxFiles = env.FRONTEND_LOG_MAX_FILES || '14'
  if (!/^[1-9]\d*[BKMG]$/.test(size) || !/^[1-9]\d*[BKMG]$/.test(totalSize)) {
    throw new Error('日志大小必须为正整数，单位须为 B、K、M 或 G')
  }
  if (!/^[1-9]\d*$/.test(maxFiles) || !Number.isSafeInteger(Number(maxFiles))) {
    throw new Error('FRONTEND_LOG_MAX_FILES 必须为正整数')
  }
  const directory = env.FRONTEND_LOG_DIR || './log/frontend'
  mkdirSync(directory, { recursive: true, mode: 0o750 })
  const stream = createStream('application.log', {
    path: directory,
    size,
    interval: '1d',
    maxFiles: Number(maxFiles),
    maxSize: totalSize,
    compress: 'gzip',
    mode: 0o640,
    teeToStdout: true,
  })
  stream.on('error', error => {
    process.stderr.write(`${JSON.stringify({
      level: 'fatal', event: 'log_write_failed', message: '写入日志失败', code: error.code,
    })}\n`)
    process.exit(1)
  })

  function log(severity, event, fields = {}) {
    if (levels[severity] < levels[level]) return
    stream.write(`${JSON.stringify({ time: new Date().toISOString(), level: severity, event, ...fields })}\n`)
  }
  stream.on('warning', error => log('warn', 'log_rotation_warning', { message: '轮转日志时出现异常', code: error.code }))
  return {
    log,
    close: () => new Promise((resolve, reject) => stream.end(error => error ? reject(error) : resolve())),
  }
}
