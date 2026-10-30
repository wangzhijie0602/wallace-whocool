import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve } from 'node:path'

const root = fileURLToPath(new URL('../', import.meta.url))
const read = (path) => readFileSync(resolve(root, path), 'utf8')
const identifier = '(?:0|[1-9]\\d*|\\d*[A-Za-z-][0-9A-Za-z-]*)'
const semver = new RegExp(`^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-${identifier}(?:\\.${identifier})*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$`)

try {
  const release = JSON.parse(read('release.json'))
  const frontend = JSON.parse(read('frontend/package.json'))
  const frontendServer = JSON.parse(read('frontend/server/package.json'))
  const backendVersion = read('backend/gradle.properties').match(/^version\s*=\s*(\S+)\s*$/m)?.[1]

  assert.equal(release.schemaVersion, 1, 'Unknown release manifest schema')
  assert.deepEqual(Object.keys(release.components).sort(), ['backend', 'frontend'], 'Expected backend and frontend component versions')
  for (const [name, version] of Object.entries({ product: release.version, ...release.components })) {
    assert.equal(typeof version, 'string', `${name} version must be a string`)
    assert.ok(semver.test(version), `${name} has an invalid semantic version: ${version}`)
  }
  assert.equal(release.components.backend, backendVersion, 'Backend version differs from release.json')
  assert.equal(release.components.frontend, frontend.version, 'Frontend version differs from release.json')
  assert.equal(frontend.version, frontendServer.version, 'Frontend production server version differs from frontend')
  assert.equal(read('.env.example').match(/^IMAGE_TAG=(\S+)$/m)?.[1], release.version, 'Example image tag differs from release.json')

  const tagIndex = process.argv.indexOf('--tag')
  const tag = tagIndex >= 0
    ? process.argv[tagIndex + 1]
    : process.env.GITHUB_REF_TYPE === 'tag' ? process.env.GITHUB_REF_NAME : undefined
  if (tagIndex >= 0) assert.ok(tag, '--tag requires a tag name')
  if (tag) {
    const expected = new Set([
      `v${release.version}`,
      `backend/v${release.components.backend}`,
      `frontend/v${release.components.frontend}`,
    ])
    assert.ok(expected.has(tag), `Tag ${tag} does not match the release manifest`)
  }
  console.log(`Versions OK: product=${release.version}, backend=${backendVersion}, frontend=${frontend.version}`)
  if (tag) console.log(`Tag OK: ${tag}`)
} catch (error) {
  console.error(`Version check failed: ${error.message}`)
  process.exitCode = 1
}
