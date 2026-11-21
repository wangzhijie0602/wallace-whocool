/** 公开健康接口返回的状态与可选健康分组。 */
export interface HealthResponse {
  readonly status: string
  readonly groups?: readonly string[]
}
