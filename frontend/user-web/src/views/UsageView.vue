<script setup lang="ts">
import { onMounted } from 'vue'
import { formatUtcTime } from '../utils/time'
import UsageTrendPanel from '../components/UsageTrendPanel.vue'
import { useUsageView } from '../composables/useUsageView'

const {
  pageSize,
  quota,
  summary,
  records,
  total,
  page,
  loading,
  tokenPercent,
  costPercent,
  formatCost,
  sceneLabel,
  loadRecords,
  loadAll,
  exportCsv
} = useUsageView()

onMounted(loadAll)
</script>

<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h1>用量</h1>
        <p>本月配额和每次 AI 调用的 token、成本、耗时。</p>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="exportCsv">导出 CSV</el-button>
        <el-button text :loading="loading" @click="loadAll">刷新</el-button>
      </div>
    </div>

    <div class="usage-cards">
      <div class="usage-card">
        <span>本月 tokens</span>
        <b>{{ (quota?.tokensUsed || 0).toLocaleString() }}</b>
        <small>配额 {{ (quota?.tokenQuota || 0).toLocaleString() }}</small>
        <div class="bar"><i :style="{ width: `${tokenPercent}%` }" /></div>
        <em>{{ tokenPercent }}%</em>
      </div>
      <div class="usage-card">
        <span>本月成本</span>
        <b>{{ formatCost(quota?.costUsed) }}</b>
        <small>配额 {{ formatCost(quota?.costQuota) }}</small>
        <div class="bar"><i :style="{ width: `${costPercent}%` }" /></div>
        <em>{{ costPercent }}%</em>
      </div>
      <div class="usage-card">
        <span>调用次数</span>
        <b>{{ total }}</b>
        <small>问答 / 向量化等 AI 调用</small>
      </div>
      <div class="usage-card">
        <span>重置时间</span>
        <b class="small-value">{{ formatUtcTime(quota?.resetAt) }}</b>
        <small>{{ quota?.month || '-' }} 月度配额</small>
      </div>
    </div>

    <UsageTrendPanel :summary="summary" />

    <section class="usage-panel">
      <div class="panel-head">
        <div>
          <div class="eyebrow">AI USAGE</div>
          <h2>调用明细</h2>
        </div>
        <span class="panel-note">单价快照写入每条记录，后续改价不影响历史</span>
      </div>

      <div v-if="loading && records.length === 0" class="empty">正在加载用量…</div>
      <div v-else-if="records.length === 0" class="empty">
        还没有 AI 调用。去问答页问一个问题试试。
      </div>

      <div v-else class="usage-list">
        <div class="usage-head">
          <span>时间</span>
          <span>场景</span>
          <span>模型</span>
          <span>Tokens</span>
          <span>成本</span>
          <span>耗时</span>
          <span>状态</span>
        </div>
        <div v-for="record in records" :key="record.id" class="usage-row">
          <span class="time">{{ formatUtcTime(record.createdAt) }}</span>
          <span>{{ sceneLabel(record.scene) }}</span>
          <span class="model">{{ record.model }}</span>
          <span>{{ record.totalTokens.toLocaleString() }}</span>
          <span>{{ formatCost(record.cost) }}</span>
          <span>{{ record.latencyMs ? `${record.latencyMs} ms` : '-' }}</span>
          <span>
            <span class="status" :class="record.status.toLowerCase()">{{ record.status }}</span>
          </span>
        </div>
      </div>

      <div v-if="total > pageSize" class="pager">
        <el-pagination
          v-model:current-page="page"
          background
          layout="prev, pager, next"
          :page-size="pageSize"
          :total="total"
          @current-change="loadRecords"
        />
      </div>
    </section>
  </div>
</template>

<style scoped src="../styles/usage-shared.css"></style>
<style scoped src="./usage-view.css"></style>
