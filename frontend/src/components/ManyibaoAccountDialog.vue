<script setup lang="ts">
import { ref } from 'vue'
import { ElDialog } from 'element-plus'
import ManyibaoAccountManager from './ManyibaoAccountManager.vue'
defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; changed: [] }>()
const busy = ref(false)
</script>

<template>
  <ElDialog class="account-manager-dialog" :model-value="modelValue" title="管理满意堡账号" width="min(1100px, 96vw)" top="6vh" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy" destroy-on-close @update:model-value="value => { if (!busy) emit('update:modelValue', value) }">
    <div class="account-manager-content"><ManyibaoAccountManager v-if="modelValue" embedded @changed="emit('changed')" @busy="busy = $event" /></div>
  </ElDialog>
</template>

<style scoped>
.account-manager-content { max-height:calc(88vh - 80px); overflow:auto; }
</style>

<style>
.account-manager-dialog .el-dialog__header { min-height:24px; padding-bottom:12px; }
.account-manager-dialog .el-dialog__title { position:absolute; width:1px; height:1px; padding:0; overflow:hidden; clip-path:inset(50%); white-space:nowrap; }
</style>
