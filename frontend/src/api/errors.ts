import axios from 'axios'

const fallbackMessage = '操作未完成，请重试。'

/** 从 API 错误中提取可展示的文案。响应格式异常时使用通用提示。 */
export function errorMessage(error: unknown): string {
  if (!axios.isAxiosError<{ message?: unknown }>(error)) return fallbackMessage
  if (!error.response) return '暂时无法连接服务，请稍后重试。'

  const message = error.response.data?.message
  return typeof message === 'string' && message.trim() ? message : fallbackMessage
}
