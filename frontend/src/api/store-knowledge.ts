import { http } from './http'

/** 当前门店的文本资料。有效期包含当日，留空表示长期有效。 */
export interface KnowledgeDraft {
  title: string
  source: string
  content: string
  expiresOn: string | null
}

/** 每次修订递增版本，编辑和删除均须核对。 */
export interface KnowledgeDocument extends KnowledgeDraft {
  id: string
  version: number
  updatedAt: string
}

/** answer 从 1 开始，空值表示候选片段尚未确认为答案。 */
export interface KnowledgeResult {
  citations: (Omit<KnowledgeDocument, 'content' | 'updatedAt'> & { line: number; excerpt: string })[]
  fingerprint: string | null
  answer: number | null
  notice: string
}

const path = (account: number) => `/manyibao-accounts/${account}/ai/knowledge`

/** 只管理当前用户、当前门店的文档。只有携带上次检索指纹才请求模型。 */
export const knowledgeApi = {
  list: (account: number, signal: AbortSignal) => http.get<KnowledgeDocument[]>(path(account), { signal }),
  create: (account: number, draft: KnowledgeDraft, signal: AbortSignal) => http.post(path(account), draft, { signal }),
  update: (account: number, doc: KnowledgeDocument, draft: KnowledgeDraft, signal: AbortSignal) =>
    http.put(`${path(account)}/${doc.id}`, { ...draft, version: doc.version }, { signal }),
  remove: (account: number, doc: KnowledgeDocument, signal: AbortSignal) =>
    http.delete(`${path(account)}/${doc.id}`, { params: { version: doc.version }, signal }),
  query: (account: number, question: string, fingerprint: string | undefined, signal: AbortSignal) =>
    http.post<KnowledgeResult>(path(account) + '/query', { question, fingerprint }, { signal, timeout: 120000 }),
}
