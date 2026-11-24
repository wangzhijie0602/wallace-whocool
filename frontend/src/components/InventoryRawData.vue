<script setup lang="ts">
import type { InventoryMaterial } from '../types/inventory'

defineProps<{ rows: InventoryMaterial[] }>()
</script>

<template>
  <div v-if="rows.length" class="table-scroll mobile-record-scroll">
    <table class="users-table mobile-record-list" role="table" aria-label="盘点原始数据">
      <thead role="rowgroup">
        <tr role="row">
          <th role="columnheader" scope="col">物料编码</th>
          <th role="columnheader" scope="col">物料名称</th>
          <th role="columnheader" scope="col">单位</th>
          <th role="columnheader" scope="col">实盘数量</th>
          <th role="columnheader" scope="col">理论数量</th>
          <th role="columnheader" scope="col">调整数量</th>
          <th role="columnheader" scope="col">累计数量</th>
        </tr>
      </thead>
      <tbody role="rowgroup">
        <tr v-for="row in rows" :key="row.index" role="row">
          <td role="cell" data-mobile="field" data-label="物料编码">{{ row.code }}</td>
          <td role="cell" data-mobile="title">{{ row.name }}</td>
          <td role="cell" data-mobile="field" data-label="单位">{{ row.unit }}</td>
          <td role="cell" data-mobile="field" data-label="实盘数量">{{ row.factQty ?? '—' }}</td>
          <td role="cell" data-mobile="field" data-label="理论数量">{{ row.theryQty ?? '—' }}</td>
          <td role="cell" data-mobile="field" data-label="调整数量">{{ row.adjustedQty ?? '—' }}</td>
          <td role="cell" data-mobile="field" data-label="累计数量">{{ row.accQty ?? '—' }}</td>
        </tr>
      </tbody>
    </table>
  </div>
  <p v-else role="status" class="inventory-list-state">没有匹配的物料</p>
</template>
