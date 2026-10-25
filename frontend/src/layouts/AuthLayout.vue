<script setup lang="ts">
import { RouterLink } from 'vue-router'
</script>

<template>
  <main class="auth-page">
    <section class="auth-story">
      <RouterLink class="brand" to="/login">
        <span class="brand-mark">W</span>
        <span>
          华莱士弧酷
          <small>Wallace WhoCool</small>
        </span>
      </RouterLink>
      <div class="auth-story-copy">
        <p class="eyebrow">WELCOME TO YOUR WORKSPACE</p>
        <h1>
          从这里，
          <br />
          开启新的协作。
        </h1>
        <p>一个账号，连接你的工作空间。</p>
      </div>
      <span class="auth-story-footer">简单连接 · 有序协作</span>
    </section>
    <section class="auth-form-panel">
      <div class="auth-form-content"><slot /></div>
    </section>
  </main>
</template>
