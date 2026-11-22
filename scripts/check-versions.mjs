import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve } from 'node:path'

const root = fileURLToPath(new URL('../', import.meta.url))
const read = (path) => readFileSync(resolve(root, path), 'utf8')
const MAX_IMAGE_TAG_LENGTH = 128
const identifier = '(?:0|[1-9]\\d*|\\d*[A-Za-z-][0-9A-Za-z-]*)'
const semver = new RegExp(`^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-${identifier}(?:\\.${identifier})*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$`)

try {
  const version = read('VERSION').trim()
  assert.ok(semver.test(version), `VERSION has an invalid semantic version: ${version}`)
  // CI 和 Compose 直接把 VERSION 用作镜像标签。SemVer 的构建元数据只适用于应用版本。
  assert.ok(!version.includes('+') && version.length <= MAX_IMAGE_TAG_LENGTH,
    'VERSION must also be a valid image tag: at most 128 characters and no +build metadata')
  for (const path of ['frontend/package.json', 'frontend/server/package.json']) {
    assert.ok(!Object.hasOwn(JSON.parse(read(path)), 'version'), `${path} must use the root VERSION instead of a separate version`)
  }

  const tagIndex = process.argv.indexOf('--tag')
  const tag = tagIndex >= 0
    ? process.argv[tagIndex + 1]
    : process.env.GITHUB_REF_TYPE === 'tag' ? process.env.GITHUB_REF_NAME : undefined
  if (tagIndex >= 0) assert.ok(tag, '--tag requires a tag name')
  if (tag) {
    assert.equal(tag, `v${version}`, `Tag ${tag} does not match VERSION`)
  }
  console.log(`Project version OK: ${version}`)
  if (tag) console.log(`Tag OK: ${tag}`)
} catch (error) {
  console.error(`Version check failed: ${error.message}`)
  process.exitCode = 1
}
