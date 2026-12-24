import { backgroundPost } from './background-tasks'

/** 单日数据缺失与未授权分别展示，二者都没有业务时间。 */
export interface DailyReport {
  day: string
  generatedAt: string
  sections: {
    module: 'sales' | 'demand' | 'scrap' | 'inventory'
    title: string
    status: 'READY' | 'MISSING' | 'DENIED'
    dataTime: string | null
    lines: string[]
  }[]
  analysis: string
  notice: string
}

/** 同店同日复用后台任务，只有显式更新或上次失败才重跑。停止等待不取消后台任务。 */
export function dailyReport(accountId: number, day: string, refresh: boolean, signal: AbortSignal) {
  return backgroundPost<DailyReport>(`/manyibao-accounts/${accountId}/ai/daily`, null, {
    params: { day, refresh }, signal,
  })
}
