import axios from 'axios'

export function errorMessage(error: unknown): string {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    if (!error.response) return '暂时无法连接服务，请稍后重试。'
    return error.response.data?.message || '操作未完成，请重试。'
  }
  return '操作未完成，请重试。'
}
