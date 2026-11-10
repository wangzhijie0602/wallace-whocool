import { http } from './http'
import type { Page } from '../types/auth'

export interface CatalogField {
  name: string
  label: string
  type: 'text' | 'decimal' | 'json' | 'status'
  required: boolean
  editable: boolean
}
export interface CatalogTable {
  name: string
  label: string
  description: string
  editable: boolean
  keys: string[]
  generatedKey: boolean
  fields: CatalogField[]
}
export type CatalogRow = Record<string, string | null>
export interface CatalogMutation {
  keys?: CatalogRow
  values?: CatalogRow
  version?: string | null
}
export const catalogApi = {
  completePending: (id: string, data: CatalogMutation) => http.post(`/admin/catalog/pending/${id}/complete`, data),
  statuses: () => http.get<string[]>('/admin/catalog/statuses'),
  choices: (kind: 'products' | 'materials', query = '') => http.get<CatalogChoice[]>(`/admin/catalog/choices/${kind}`, { params: { query } }),
  recipe: (code: string) => http.get<CatalogRecipe>(`/admin/catalog/recipes/${encodeURIComponent(code)}`),
  saveRecipe: (code: string, version: string, lines: RecipeInput[]) => http.put(`/admin/catalog/recipes/${encodeURIComponent(code)}`, { version, lines }),
  tables: () => http.get<CatalogTable[]>('/admin/catalog/tables'),
  list: (table: string, page: number, query: string, filters: { status?: string; targetTable?: string } = {}) =>
    http.get<Page<CatalogRow>>(table === 'catalog_pending_items' ? '/admin/catalog/pending' : `/admin/catalog/${table}`, { params: { page, size: 20, query, ...filters } }),
  create: (table: string, data: CatalogMutation) => http.post(`/admin/catalog/${table}`, data),
  update: (table: string, data: CatalogMutation) => http.put(`/admin/catalog/${table}`, data),
  remove: (table: string, data: CatalogMutation) => http.delete(`/admin/catalog/${table}`, { data }),
}
export interface CatalogChoice { code: string; name: string; unit: string | null }
export interface RecipeInput { id: string | null; materialCode: string; quantity: string }
export interface CatalogRecipe { productCode: string; productName: string; version: string; lines: (RecipeInput & { materialName: string; unit: string | null })[] }
