<script setup lang="ts">
import { computed } from 'vue'
import type { UsageSummary } from '../api/types'
import { formatCost, sceneLabel, sourceLabel } from '../utils/usageDisplay'

const props = defineProps<{
  summary: UsageSummary | null
}>()

const maxDailyTokens = computed(() => {
  const daily = props.summary?.daily ?? []
  return Math.max(1, ...daily.map((day) => day.tokens))
})

function barHeight(tokens: number) {
  if (!tokens) {
    return '0%'
  }
  return `${Math.max(4, Math.round((tokens / maxDailyTokens.value) * 100))}%`
}
</script>

<template>
  <section class="usage-panel trend-panel">
    <div class="panel-head">
      <div>
        <div class="eyebrow">LAST {{ summary?.days || 7 }} DAYS</div>
        <h2>用量趋势</h2>
      </div>
      <span class="panel-note">UTC 日期 · 失败 {{ summary?.errors || 0 }} 次</span>
    </div>

    <div class="trend-totals">
      <span
        ><b>{{ (summary?.calls || 0).toLocaleString() }}</b> 调用</span
      >
      <span
        ><b>{{ (summary?.tokens || 0).toLocaleString() }}</b> tokens</span
      >
      <span
        ><b>{{ formatCost(summary?.cost) }}</b> 成本</span
      >
    </div>

    <div v-if="summary" class="bar-chart">
      <div
        v-for="day in summary.daily"
        :key="day.date"
        class="bar-col"
        :title="`${day.date} · ${day.calls} 次 · ${day.tokens} tokens`"
      >
        <div class="bar-track">
          <i :style="{ height: barHeight(day.tokens) }" />
        </div>
        <span>{{ day.date.slice(5) }}</span>
      </div>
    </div>

    <div v-if="summary" class="breakdowns">
      <div>
        <h3>按场景</h3>
        <p v-for="item in summary.scenes" :key="item.label">
          <span>{{ sceneLabel(item.label) }} · {{ item.calls }} 次</span>
          <b>{{ item.tokens.toLocaleString() }} tokens · {{ formatCost(item.cost) }}</b>
        </p>
        <p v-if="summary.scenes.length === 0" class="muted">暂无调用</p>
      </div>
      <div>
        <h3>按来源</h3>
        <p v-for="item in summary.sources" :key="item.label">
          <span>{{ sourceLabel(item.label) }} · {{ item.calls }} 次</span>
          <b>{{ item.tokens.toLocaleString() }} tokens · {{ formatCost(item.cost) }}</b>
        </p>
        <p v-if="summary.sources.length === 0" class="muted">暂无调用</p>
      </div>
    </div>
  </section>
</template>

<style scoped src="../styles/usage-shared.css"></style>
<style scoped src="./usage-trend-panel.css"></style>
