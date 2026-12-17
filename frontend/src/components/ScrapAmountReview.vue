<script setup lang="ts">
import { useAuthStore } from '../stores/auth'
import { viewUnitPricePermission } from '../utils/roles'

defineProps<{ amounts?: string[] }>()
const auth = useAuthStore()
</script>

<template>
  <details v-if="auth.can(viewUnitPricePermission) && amounts?.length">
    <summary>报废金额复核</summary>
    <p>仅本次展示。缺少估价的分组不计合计，零金额按原值显示。</p>
    <ul><li v-for="(line, index) in amounts" :key="index">{{ line }}</li></ul>
  </details>
</template>

<style scoped>
details { margin-top: 12px; overflow-wrap: anywhere; }
summary { cursor: pointer; line-height: 44px; font-weight: 600; }
ul { padding-left: 18px; }
</style>
