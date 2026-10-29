<script setup lang="ts">
import AppShell from '../layouts/AppShell.vue'
import ManyibaoAccountManager from '../components/ManyibaoAccountManager.vue'
</script>

<template>
  <AppShell>
    <section class="page-heading">
      <p class="eyebrow">我的业务账号</p>
      <h1>满意堡账号</h1>
      <p class="description">
        集中管理你的满意堡账号、密码和备注，仅自己可见。
      </p>
    </section>
    <ManyibaoAccountManager />
  </AppShell>
</template>
