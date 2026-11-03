<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { evaluateLedgerExpression } from '../utils/ledger-calculator'

defineProps<{ suspended?: boolean; inlineOnMobile?: boolean }>()
const open = ref(false), expression = ref(''), result = ref(''), error = ref('')
const field = ref<HTMLInputElement | null>(null)
const keys = ['(', ')', '⌫', 'AC', '7', '8', '9', '÷', '4', '5', '6', '×', '1', '2', '3', '−', '0', '.', '=', '+']
async function toggle() {
  open.value = !open.value
  if (open.value) { await nextTick(); field.value?.focus() }
}
function calculate() {
  try { result.value = evaluateLedgerExpression(expression.value); error.value = '' }
  catch (cause) { result.value = ''; error.value = cause instanceof Error ? cause.message : '请检查算式' }
}
function press(key: string) {
  if (key === '=') { calculate(); return }
  if (key === 'AC') { expression.value = ''; result.value = '' }
  else if (key === '⌫') expression.value = expression.value.slice(0, -1)
  else if (expression.value.length < 160) expression.value += key
  error.value = ''; result.value = ''
}
</script>

<template>
  <Teleport to="body" :disabled="inlineOnMobile">
    <aside v-show="!suspended" class="ledger-calculator" :class="{ expanded: open, 'calculator-inline-mobile': inlineOnMobile }" aria-label="台账计算器">
      <button class="calculator-toggle" :aria-label="open ? '收起计算器' : '展开计算器'" :aria-expanded="open" @click="toggle">
        <span aria-hidden="true">{{ open ? '›' : '‹' }}</span><span class="calculator-tab-label">计算器</span>
      </button>
      <section v-if="open" class="calculator-panel" aria-label="计算器面板" @keydown.esc.stop="open = false">
        <h3>计算器</h3>
        <input ref="field" v-model="expression" aria-label="计算器算式" placeholder="输入算式，如 (12 + 3) × 2" autocomplete="off" maxlength="160" @input="error = ''; result = ''" @keydown.enter.prevent="calculate" />
        <output aria-label="计算结果" aria-live="polite">{{ result || '—' }}</output>
        <p v-if="error" class="calculator-error" role="alert">{{ error }}</p>
        <div class="calculator-keys">
          <button v-for="key in keys" :key="key" :class="{ equals: key === '=' }" :aria-label="key === '⌫' ? '删除末位' : key === 'AC' ? '清空算式' : key" @click="press(key)">{{ key }}</button>
        </div>
        <small>支持括号与四则运算，结果最多保留 8 位小数。</small>
      </section>
    </aside>
  </Teleport>
</template>

<style scoped>
.ledger-calculator { position:fixed; right:0; top:28vh; z-index:1900; display:flex; align-items:flex-start; filter:drop-shadow(0 5px 15px #18372822); }
.calculator-toggle { display:flex; flex-direction:column; align-items:center; gap:5px; width:32px; padding:12px 5px; border:1px solid #cad9cf; border-right:0; border-radius:9px 0 0 9px; background:#f3f8f4; color:#286a51; cursor:pointer; }
.calculator-toggle > span:first-child { font-size:27px; line-height:23px; }
.calculator-tab-label { writing-mode:vertical-rl; letter-spacing:3px; font-size:12px; }
.calculator-panel { box-sizing:border-box; width:min(300px, calc(100vw - 40px)); padding:18px; border:1px solid #cad9cf; border-radius:0 0 0 10px; background:#fff; }
h3 { font-size:16px; margin:0 0 14px; color:#254f3d; }
input { box-sizing:border-box; width:100%; padding:10px; font:inherit; font-size:14px; border:1px solid #cbd9cf; border-radius:6px; }
output { display:block; text-align:right; margin:12px 0; min-height:30px; overflow-wrap:anywhere; color:#214f3b; font-size:24px; font-variant-numeric:tabular-nums; }
.calculator-error { font-size:12px; color:#b63c3c; margin:0 0 12px; }
.calculator-keys { display:grid; grid-template-columns:repeat(4, 1fr); gap:7px; }
.calculator-keys button { border:1px solid #e0e8e2; border-radius:6px; background:#f5f8f5; padding:10px 0; font:inherit; color:#305b46; cursor:pointer; }
.calculator-keys button:hover { background:#e8f1eb; }
.calculator-keys .equals { background:#2f7357; color:#fff; border-color:#2f7357; }
small { display:block; margin-top:13px; font-size:11px; line-height:1.6; color:#798b7f; }
@media(max-height:650px) { .ledger-calculator { top:10vh; } .calculator-panel { max-height:85vh; overflow:auto; } }
@media (max-width: 760px) {
  .calculator-inline-mobile { position: static; filter: none; }
  .calculator-inline-mobile .calculator-toggle {
    flex-direction: row-reverse;
    justify-content: center;
    width: auto;
    min-height: 44px;
    padding: 0 10px;
    border: 1px solid #cad9cf;
    border-radius: 8px;
  }
  .calculator-inline-mobile .calculator-toggle > span:first-child { transform: rotate(-90deg); }
  .calculator-inline-mobile .calculator-tab-label { writing-mode: horizontal-tb; letter-spacing: normal; font-size: 13px; }
  .calculator-inline-mobile .calculator-panel {
    position: absolute;
    top: calc(100% + 6px);
    right: 0;
    width: min(300px, 100%);
    border-radius: 10px;
    box-shadow: 0 5px 15px #18372822;
  }
  .calculator-inline-mobile input { font-size: 16px; }
}
</style>
