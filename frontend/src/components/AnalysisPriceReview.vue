<script setup lang="ts">
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

defineProps<{ kind: 'scrap' | 'demand'; amounts?: string[] }>()
const auth = useAuthStore()
</script>

<template>
  <details v-if="auth.can(viewUnitPricePermission) && amounts?.length">
    <summary>{{ kind === 'demand' ? '本店采购价与共享参考价' : '报废金额复核' }}</summary>
    <p v-if="kind === 'demand'">本店均价按单据金额合计除以标准数量，单位为元/所示单位。共享参考价不补缺价。「—」表示缺少可用数据。价格仅本次展示。</p>
    <p v-else>仅本次展示。缺少估价的分组不计合计，零金额按原值显示。</p>
    <ul><li v-for="(line, index) in amounts" :key="index">{{ line }}</li></ul>
  </details>
</template>

<style scoped>
details { margin-top: 12px; overflow-wrap: anywhere; }
summary { cursor: pointer; line-height: 44px; font-weight: 600; }
ul { padding-left: 18px; }
</style>
