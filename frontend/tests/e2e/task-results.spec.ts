import { expect, test } from '@playwright/test'
import type { AxiosResponse } from 'axios'
import { createTaskResults } from '../../src/api/task-results'

function response(status: number) {
  return { status } as AxiosResponse
}

test('a task already complete at registration needs no later event', async () => {
  const tasks = createTaskResults(async () => response(200))
  tasks.setConnected(true)
  tasks.notify()
  await expect(tasks.wait('fast')).resolves.toMatchObject({ status: 200 })
})

test('shared receipt coalesces events during a pending read and cancels independently', async () => {
  const signals: AbortSignal[] = []
  const tasks = createTaskResults(async (_, signal) => {
    signals.push(signal)
    return response(signals.length === 1 ? 202 : 200)
  })
  tasks.setConnected(true)
  const controller = new AbortController()
  const closed = tasks.wait('shared', controller.signal)
  const first = tasks.wait('shared')
  const second = tasks.wait('shared')
  tasks.notify()
  tasks.notify()
  controller.abort()
  await expect(closed).rejects.toMatchObject({ name: 'AbortError' })
  expect(signals[0].aborted).toBe(false)
  expect(await first).toBe(await second)
  expect(signals).toHaveLength(2)
})

test('the last cancellation and session reset abort reads without affecting a reused id', async () => {
  const signals: AbortSignal[] = []
  const tasks = createTaskResults(async (_, signal) => {
    signals.push(signal)
    return response(200)
  })
  const controller = new AbortController()
  const closed = tasks.wait('id', controller.signal)
  controller.abort()
  const loggedOut = tasks.wait('id')
  tasks.reset()
  const current = tasks.wait('id')
  await expect(closed).rejects.toMatchObject({ name: 'AbortError' })
  await expect(loggedOut).rejects.toMatchObject({ name: 'AbortError' })
  await expect(current).resolves.toMatchObject({ status: 200 })
  expect(signals.map(signal => signal.aborted)).toEqual([true, true, false])
})

test('permission failures reach all waiters and are never cached', async () => {
  let calls = 0
  const tasks = createTaskResults(async () => {
    if (++calls === 1) throw new Error('403')
    return response(200)
  })
  const results = await Promise.allSettled([tasks.wait('id'), tasks.wait('id')])
  expect(results.map(result => result.status)).toEqual(['rejected', 'rejected'])
  await expect(tasks.wait('id')).resolves.toMatchObject({ status: 200 })
  expect(calls).toBe(2)
})
