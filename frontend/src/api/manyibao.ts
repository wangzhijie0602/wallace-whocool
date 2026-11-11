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

export const manyibaoApi = {
  get: (id: number, signal?: AbortSignal) => http.get<ManyibaoAccount>(`/manyibao-accounts/${id}`, { signal }),
  list: (page: number, query: string) =>
    http.get<{ items: ManyibaoAccount[]; total: number }>(
      '/manyibao-accounts',
      {
        params: { page, size: 20, query },
      },
    ),
  create: (body: ManyibaoAccountInput) =>
    http.post<ManyibaoAccount>('/manyibao-accounts', body),
  update: (id: number, body: ManyibaoAccountInput) =>
    http.put<ManyibaoAccount>(`/manyibao-accounts/${id}`, body),
  password: (id: number) =>
    http.post<{ password: string }>(`/manyibao-accounts/${id}/password`),
  delete: (id: number) => http.delete<void>(`/manyibao-accounts/${id}`),
}
