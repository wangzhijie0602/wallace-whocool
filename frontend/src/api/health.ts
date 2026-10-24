import type { HealthResponse } from '../types/health'
import { http } from './http'

export async function fetchHealth(): Promise<HealthResponse> {
  const { data } = await http.get<HealthResponse>('/actuator/health')
  if (typeof data?.status !== 'string') {
    throw new Error('Invalid health response')
  }
  return data
}
