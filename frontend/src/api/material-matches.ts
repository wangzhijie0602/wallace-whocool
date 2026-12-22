import { http } from './http'

/** 相同编码物料已归并，依据与风险必须一起展示。 */
export interface MaterialCandidate {
  code: string
  name: string
  unit: string
  reasons: string[]
  warnings: string[]
  references: string[]
}

/** 配送草稿与候选资料的一次快照，不包含默认选择。 */
export interface MaterialPreview {
  draft: {
    code: string
    name: string
    specification: string
    unit: string
    conversionUnit: string
    materialCode: string
  }
  candidates: MaterialCandidate[]
  fingerprint: string
}

/** 保存时记录的配送和物料名称，独立于后续的资料编辑。 */
export interface MatchHistory {
  deliveryCode: string
  deliveryName: string
  specification: string
  deliveryUnit: string
  materialCode: string
  materialName: string
  standardUnit: string
  factor: string
  conversionUnit: string
  basis: string
  actorId: string
  confirmedAt: string
}

const root = '/admin/catalog/material-matches'

/** 预览仅读取正式资料。模型只能解释摘要，人工确认后才将草稿转正。 */
export const materialMatches = {
  preview: (id: string, signal: AbortSignal) => http.get<MaterialPreview>(`${root}/${id}`, { signal }),
  recent: (signal: AbortSignal) => http.get<MatchHistory[]>(`${root}/recent`, { signal }),
  explain: (id: string, fingerprint: string, signal: AbortSignal) =>
    http.post<{ analysis: string; notice: string }>(`${root}/${id}/explain`, null, { params: { fingerprint }, signal, timeout: 120000 }),
  confirm: (id: string, fingerprint: string, materialCode: string, factor: string, unit: string) =>
    http.post(`${root}/${id}/confirm`, { fingerprint, materialCode, factor, unit, confirmed: true }),
}
