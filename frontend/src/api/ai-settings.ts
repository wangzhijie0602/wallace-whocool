import { http } from './http'

/** 全站 AI 限制。resetMinute 为北京时间零点起的分钟数，保存时原样提交读取的版本号。 */
export interface AiSettings {
  dailyLimit: number
  resetMinute: number
  userConcurrency: number
  instanceConcurrency: number
  maxTokens: number
  version: number
}

/** 仅超级管理员可读写。并发编辑返回 409，需重新读取后再修改。 */
export const aiSettingsApi = {
  get: () => http.get<AiSettings>('/admin/ai-settings'),
  save: (settings: AiSettings) => http.put<AiSettings>('/admin/ai-settings', settings),
}
