<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import { catalogApi, type CatalogChoice, type RecipeInput } from '../api/catalog'
import { errorMessage } from '../api/errors'
const props = defineProps<{ modelValue: boolean; productCode: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; saved: [] }>()
const code = ref(''), version = ref(''), lines = ref<RecipeInput[]>([])
const products = ref<CatalogChoice[]>([]), materials = ref<CatalogChoice[]>([])
const productResults = ref<CatalogChoice[]>([]), productsLoading = ref(false)
const loading = ref(false), busy = ref(false), error = ref('')
let generation = 0, productQuery = 0, materialQuery = 0
const materialSearch = ref(new Map<RecipeInput, { token: number; query: string; results: CatalogChoice[]; loading: boolean; failed?: boolean }>())
let materialSearchToken = 0
function materialNameScore(name: string, productName: string) {
  const normalize = (value: string) => value.normalize('NFKC').toLocaleLowerCase().replace(/[\p{P}\p{Z}\s]/gu, '')
  const a = normalize(name), b = normalize(productName)
  if (!a || !b) return 0
  if (a === b) return 3
  if (a.includes(b) || b.includes(a)) return 2 + Math.min(a.length, b.length) / Math.max(a.length, b.length)
  const pairs = (value: string) => new Set(Array.from({ length: Math.max(0, value.length - 1) }, (_, i) => value.slice(i, i + 2)))
  const left = pairs(a), right = pairs(b)
  const common = [...left].filter(pair => right.has(pair)).length
  if (common) return 2 * common / (left.size + right.size)
  return [...new Set(a)].filter(character => b.includes(character)).length / Math.max(a.length, b.length) / 4
}
function openMaterials(line: RecipeInput, opened: boolean) {
  const state = materialSearch.value.get(line)
  if (opened && (!state || state.failed)) void searchMaterials(line, state?.query || '')
}
async function searchMaterials(line: RecipeInput, query: string) {
  const previous = materialSearch.value.get(line)
  if (previous?.query === query && !previous.failed) return
  const token = ++materialSearchToken, currentGeneration = generation
  materialSearch.value.set(line, { token, query, results: [], loading: true })
  const current = () => props.modelValue && currentGeneration === generation && materialSearch.value.get(line)?.token === token && lines.value.includes(line)
  try {
    const productName = products.value.find(item => item.code === code.value)?.name || ''
    let result: CatalogChoice[]
    if (query.trim() || !productName) result = (await catalogApi.choices('materials', query)).data
    else {
      // 同名候选单独查询，避免被普通候选的返回数量限制截断。
      const [base, similar] = await Promise.all([
        catalogApi.choices('materials'),
        catalogApi.choices('materials', productName).catch(() => ({ data: [] as CatalogChoice[] })),
      ])
      result = [...new Map([...base.data, ...similar.data].map(item => [item.code, item])).values()]
        .map(item => ({ item, score: materialNameScore(item.name, productName) }))
        .sort((a, b) => b.score - a.score || a.item.code.localeCompare(b.item.code))
        .map(({ item }) => item)
    }
    if (!current()) return
    materialSearch.value.set(line, { token, query, results: result, loading: false })
    // 回显及单位使用独立缓存，搜索列表仅展示本次结果。
    materials.value = [...new Map([...materials.value, ...result].map(item => [item.code, item])).values()]
  } catch (cause) {
    if (current()) { materialSearch.value.set(line, { token, query, results: [], loading: false, failed: true }); error.value = errorMessage(cause) }
  }
}
async function choices(kind: 'products' | 'materials', query = '') {
  const token = kind === 'products' ? ++productQuery : ++materialQuery
  if (kind === 'products') { productResults.value = []; productsLoading.value = true; error.value = '' }
  try {
    const result = (await catalogApi.choices(kind, query)).data
    if (kind === 'products' && token === productQuery && props.modelValue) {
      productResults.value = result
      products.value = [...new Map([...products.value, ...result].map(row => [row.code, row])).values()]
    }
    if (kind === 'materials' && token === materialQuery) materials.value = [...new Map([...materials.value, ...result].map(row => [row.code, row])).values()]
  } catch (cause) {
    if (props.modelValue && token === (kind === 'products' ? productQuery : materialQuery)) error.value = errorMessage(cause)
  } finally {
    if (kind === 'products' && token === productQuery) productsLoading.value = false
  }
}
async function selectProduct(value: string) {
  const token = ++generation
  code.value = value; version.value = ''; lines.value = []; loading.value = true; error.value = ''
  try {
    const result = (await catalogApi.recipe(value)).data
    if (token !== generation || !props.modelValue) return
    version.value = result.version
    lines.value = result.lines.map(row => ({ id: row.id, materialCode: row.materialCode, quantity: row.quantity }))
    const selectedProduct = { code: result.productCode, name: result.productName, unit: null }
    products.value = [...new Map([...products.value, selectedProduct].map(row => [row.code, row])).values()]
    productResults.value = [...new Map([...productResults.value, selectedProduct].map(row => [row.code, row])).values()]
    materials.value = [...new Map([...materials.value, ...result.lines.map(row => ({ code: row.materialCode, name: row.materialName, unit: row.unit }))].map(row => [row.code, row])).values()]
  } catch (cause) { if (token === generation) error.value = errorMessage(cause) }
  finally { if (token === generation) loading.value = false }
}
watch(() => props.modelValue, opened => {
  generation++
  productQuery++; materialQuery++; materialSearch.value.clear()
  productResults.value = []; productsLoading.value = false
  // 旧配方的请求失效后不会清理 loading，关闭时重置以便下次重新选商品。
  loading.value = false
  if (!opened) return
  error.value = ''; code.value = ''; version.value = ''; lines.value = []; products.value = []; materials.value = []
  void choices('materials')
  if (props.productCode) void selectProduct(props.productCode)
  else void choices('products')
})
async function save() {
  if (!code.value || !version.value || busy.value || loading.value) return
  if (lines.value.some(line => !line.materialCode || !line.quantity.trim())) { error.value = '请为每条消耗选择物料并填写用量'; return }
  busy.value = true; error.value = ''
  try {
    await catalogApi.saveRecipe(code.value, version.value, lines.value)
    emit('update:modelValue', false); emit('saved')
  } catch (cause) { error.value = errorMessage(cause) }
  finally { busy.value = false }
}
</script>
<template>
  <ElDialog :model-value="modelValue" title="编辑商品配方" width="760px" class="catalog-dialog responsive-dialog management-dialog" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy" @update:model-value="emit('update:modelValue', $event)">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" class="page-alert" />
    <ElForm label-position="top" @submit.prevent="save">
      <ElFormItem label="商品" required>
        <ElSelect :model-value="code" aria-label="商品" filterable remote :loading="productsLoading" :remote-method="query => choices('products', query)" :disabled="!!productCode || busy || loading" placeholder="输入商品名称或编码搜索" style="width:100%" @update:model-value="selectProduct">
          <ElOption v-for="item in productResults" :key="item.code" :label="`${item.name}（${item.code}）`" :value="item.code" />
        </ElSelect>
      </ElFormItem>
      <div v-for="(line, index) in lines" :key="line.id ?? `new-${index}`" class="recipe-input-row">
        <ElFormItem :label="`物料 ${index + 1}`" required>
          <ElSelect v-model="line.materialCode" :aria-label="`物料 ${index + 1}`" filterable remote :remote-method="query => searchMaterials(line, query)" @visible-change="opened => openMaterials(line, opened)" :loading="materialSearch.get(line)?.loading" :disabled="busy || loading" placeholder="搜索物料名称或编码">
            <ElOption v-for="item in materialSearch.get(line)?.results ?? materials" :key="item.code" :label="`${item.name}（${item.code}）`" :value="item.code" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="用量" required><ElInput v-model="line.quantity" :aria-label="`用量 ${index + 1}`" inputmode="decimal" :disabled="busy || loading" /></ElFormItem>
        <span class="recipe-unit">{{ materials.find(item => item.code === line.materialCode)?.unit || '单位待确认' }}</span>
        <ElButton link type="danger" :disabled="busy || loading" :aria-label="`移除物料 ${index + 1}`" @click="lines.splice(index, 1)">移除</ElButton>
      </div>
      <ElButton :disabled="!version || busy || loading" @click="lines.push({ id: null, materialCode: '', quantity: '1' })">添加物料</ElButton>
    </ElForm>
    <template #footer><ElButton :disabled="busy" @click="emit('update:modelValue', false)">取消</ElButton><ElButton type="primary" :loading="busy" :disabled="loading || !version" @click="save">保存配方</ElButton></template>
  </ElDialog>
</template>
<style scoped>
.recipe-input-row { display:grid; grid-template-columns:minmax(180px,1fr) 110px 65px 45px; gap:12px; align-items:center; }
.recipe-input-row .el-form-item { margin-bottom:14px; min-width:0; }
.recipe-unit { padding-top:12px; font-size:13px; color:#6b7d73; }
@media (max-width: 760px) {
  .recipe-input-row { grid-template-columns: minmax(0, 1fr) auto; gap: 8px 12px; padding: 10px 0; border-bottom: 1px solid #e4ebe5; }
  .recipe-input-row .el-form-item:first-child { grid-column: 1 / -1; }
  .recipe-input-row .el-form-item { margin-bottom: 0; }
  .recipe-unit { align-self: end; padding: 0 0 12px; }
  .recipe-input-row > .el-button { grid-column: 2; justify-self: end; }
}
</style>
