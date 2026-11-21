import { http } from './http'

export interface ManyibaoAccount {
  id: number
  username: string
  remark: string
  provinceCode?: string | null
  cityCode?: string | null
  createdAt: string
  updatedAt: string
  storeName?: string | null
}

export interface ManyibaoAccountInput {
  username: string
  password: string
  remark: string
  provinceCode: string
  cityCode?: string | null
}

/** 满意堡账号仅对所属用户可见。明文密码从单独的不可缓存接口获取。 */
export const manyibaoApi = {
  get: (id: number, signal?: AbortSignal) => http.get<ManyibaoAccount>(`/manyibao-accounts/${id}`, { signal }),
  list: (page: number, query: string, signal?: AbortSignal) =>
    http.get<{ items: ManyibaoAccount[]; total: number }>(
      '/manyibao-accounts',
      {
        params: { page, size: 20, query },
        signal,
      },
    ),
  create: (body: ManyibaoAccountInput) =>
    http.post<ManyibaoAccount>('/manyibao-accounts', body),
  update: (id: number, body: ManyibaoAccountInput) =>
    http.put<ManyibaoAccount>(`/manyibao-accounts/${id}`, body),
  password: (id: number, signal?: AbortSignal) =>
    http.post<{ password: string }>(`/manyibao-accounts/${id}/password`, undefined, { signal }),
  delete: (id: number) => http.delete<void>(`/manyibao-accounts/${id}`),
}
