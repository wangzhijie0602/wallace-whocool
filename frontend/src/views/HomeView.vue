<script setup lang="ts">
import { computed } from 'vue'
import { storeToRefs } from 'pinia'
import { ElAlert, ElButton, ElCard, ElTag } from 'element-plus'
import { useHealthStore } from '../stores/health'

const version = __APP_VERSION__
const health = useHealthStore()
const { status, loading, error } = storeToRefs(health)
const statusLabel = computed(() => {
  if (loading.value) return '检查中'
  if (error.value) return '连接失败'
  if (status.value === 'UP') return '连接正常'
  return status.value || '等待检查'
})
</script>

<template>
  <main class="workspace">
    <header class="topbar">
      <a class="brand" href="/">Wallace WhoCool<span>华莱士弧酷</span></a>
      <span class="version">前端 v{{ version }}</span>
    </header>

    <section class="intro">
      <p class="eyebrow">项目初始化</p>
      <h1>从这里开始。</h1>
      <p class="description">前端基础工程已准备就绪，接下来逐步实现业务功能。</p>
    </section>

    <ElCard class="connection-card" shadow="never">
      <div class="card-heading">
        <div>
          <p class="eyebrow">服务连接</p>
          <h2>后端健康检查</h2>
        </div>
        <ElTag :type="status === 'UP' ? 'success' : error ? 'danger' : 'info'" effect="light">
          {{ statusLabel }}
        </ElTag>
      </div>
      <p class="description">检查前端与后端是否可以正常通信。</p>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <ElAlert
        v-else-if="status === 'UP'"
        title="后端服务运行正常，连接成功。"
        type="success"
        :closable="false"
        show-icon
      />
      <div class="card-actions">
        <ElButton type="primary" :loading="loading" @click="health.check">检查连接</ElButton>
      </div>
    </ElCard>
  </main>
</template>
