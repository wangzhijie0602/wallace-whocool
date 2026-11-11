<script setup lang="ts">
import { RouterView } from 'vue-router'
import { ElConfigProvider } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { canAccessRoute } from './router'
</script>

<template>
  <ElConfigProvider :locale="zhCn">
    <RouterView v-slot="{ Component, route }">
      <component :is="Component" v-if="canAccessRoute(route.meta)" />
    </RouterView>
  </ElConfigProvider>
</template>
