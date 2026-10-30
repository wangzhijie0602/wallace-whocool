<template>
  <main class="auth-page">
    <section class="auth-story">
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
