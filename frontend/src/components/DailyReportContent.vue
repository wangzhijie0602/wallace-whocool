<script setup lang="ts">
import type { DailyReport } from '../api/daily-report'

defineProps<{ report: DailyReport }>()
const time = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium' })
const source = { sales: '获取', demand: '保存', scrap: '保存', inventory: '更新' }
</script>

<template>
  <article class="daily-content" aria-label="经营日报详情">
    <h3>{{ report.day }} 经营日报</h3>
    <p class="note">生成于 {{ time.format(new Date(report.generatedAt)) }} · 北京时间</p>
    <p class="note">各模块只取当天最新单日记录，可能仅含部分单据。进货和报废各展示前 5 项，盘点差异已计入报废。</p>
    <section v-if="report.analysis" class="insights">
      <h4>DeepSeek 解读</h4>
      <p>{{ report.analysis }}</p>
      <small>AI 生成，仅供参考，请结合原单核实。</small>
    </section>
    <p v-if="report.notice" class="note" role="status">{{ report.notice }}</p>
    <section v-for="item in report.sections" :key="item.module">
      <header>
        <h4>{{ item.title }}</h4>
        <small v-if="item.dataTime">{{ source[item.module] }}于 {{ time.format(new Date(item.dataTime)) }}</small>
      </header>
      <p v-if="item.status === 'DENIED'" class="note">无此模块权限</p>
      <p v-else-if="item.status === 'MISSING'" class="missing">缺少当日记录</p>
      <p v-for="(line, index) in item.lines" :key="index">{{ line }}</p>
    </section>
  </article>
</template>

<style scoped>
.daily-content { color:#243d34; line-height:1.6; overflow-wrap:anywhere; font-size:14px; }
h3, h4, p { margin:0; }
h3 { font-size:18px; }
h4 { font-size:15px; }
p { margin-top:5px; white-space:pre-wrap; }
header { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:4px; }
section { border-top:1px solid #dae5df; margin-top:14px; padding-top:12px; }
.insights { background:#edf6f1; border:0; border-radius:12px; padding:14px; }
small, .note { font-size:13px; color:#556d63; }
.missing { color:#965819; }
</style>
