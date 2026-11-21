import type { HealthResponse } from '../types/health'
import { http } from './http'

/**
 * 读取公开健康状态。只接受后端健康接口约定的响应结构。
 *
 * @throws {Error} 请求失败或响应不符合健康接口约定时抛出。
 */
export async function fetchHealth(): Promise<HealthResponse> {
  const { data } = await http.get<unknown>('/actuator/health')
  if (!isHealthResponse(data)) {
    throw new Error('Invalid health response')
  }
  return data
}

function isHealthResponse(data: unknown): data is HealthResponse {
  if (typeof data !== 'object' || data === null || !('status' in data) || typeof data.status !== 'string') {
    return false
  }

  return !('groups' in data)
    || (Array.isArray(data.groups) && data.groups.every((group: unknown) => typeof group === 'string'))
}
