<script setup lang="ts">
import type { AnalysisReport } from '../api/analysis'
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

defineProps<{
  review?: AnalysisReport['facts']['review']
  amounts?: string[]
}>()
const auth = useAuthStore()
</script>

<template>
  <section v-if="review" class="review" aria-label="盘点复核">
    <h3>跨月差异</h3>
    <p>{{ review.basis }}</p>
    <ul v-if="review.signals.length" class="signals">
      <li v-for="(line, index) in review.signals" :key="index">{{ line }}</li>
    </ul>
    <p class="hint">调整后差异 = 调整后现存 − 应存 + 报废。缺期、缺数或匹配不唯一时不连续比较。</p>
    <template v-if="auth.can(viewUnitPricePermission) && amounts?.length">
      <h3>负差异金额复核</h3>
      <p class="hint">按金额绝对值列出前 10 行，仅本次展示，不发送给模型。</p>
      <ul><li v-for="(line, index) in amounts" :key="index">{{ line }}</li></ul>
    </template>
    <h3>待核对单据</h3>
    <ul><li v-for="line in review.checks" :key="line">{{ line }}</li></ul>
  </section>
</template>

<style scoped>
.review { overflow-wrap: anywhere; line-height: 1.6; color: #31483e; }
h3 { margin: 16px 0 6px; font-size: 16px; color: #193f30; }
p, ul { margin: 5px 0; font-size: 14px; }
ul { padding-left: 20px; }
li + li { margin-top: 6px; }
.signals { list-style: none; padding: 10px 12px; background: #fff6e6; color: #764611; border-radius: 10px; }
.hint { font-size: 13px; color: #587065; }
</style>
