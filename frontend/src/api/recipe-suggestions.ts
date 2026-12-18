import { http } from './http'

/** 共享商品资料实时匹配的只读候选，行号属于参考商品。 */
export interface RecipeCandidate {
  code: string
  name: string
  version: string
  similarity: number
  lines: { id: string; materialCode: string; materialName: string; quantity: string; unit: string }[]
}

/** 预览只适用于没有配方的目标商品。 */
export interface RecipePreview {
  name: string
  version: string
  fingerprint: string
  candidates: RecipeCandidate[]
}

const path = (code: string) => `/admin/catalog/recipes/${encodeURIComponent(code)}/suggestions`

/** 匹配不调用模型。解读只发送预览标识，保存只发送人工确认过的参考行号和用量。 */
export const recipeSuggestions = {
  preview: (code: string, signal: AbortSignal) => http.get<RecipePreview>(path(code), { signal }),
  explain: (code: string, fingerprint: string, signal: AbortSignal) =>
    http.post<{ analysis: string; notice: string }>(`${path(code)}/explain`, null, { params: { fingerprint }, signal, timeout: 120000 }),
  apply: (code: string, version: string, source: RecipeCandidate, lines: { id: string; quantity: string }[]) =>
    http.post(`${path(code)}/apply`, { version, source: source.code, sourceVersion: source.version, lines, confirmed: true }),
}
