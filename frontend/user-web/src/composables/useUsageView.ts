import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import api from '../api/client'
import type { ApiResult, PageResult, Quota, UsageRecord, UsageSummary } from '../api/types'
import { formatCost, sceneLabel } from '../utils/usageDisplay'

export function useUsageView() {
  const pageSize = 20
  const quota = ref<Quota | null>(null)
  const summary = ref<UsageSummary | null>(null)
  const records = ref<UsageRecord[]>([])
  const total = ref(0)
  const page = ref(1)
  const loading = ref(false)

  const tokenPercent = computed(() => {
    if (!quota.value || quota.value.tokenQuota <= 0) return 0
    return Math.min(100, Math.round((quota.value.tokensUsed / quota.value.tokenQuota) * 100))
  })

  const costPercent = computed(() => {
    if (!quota.value || quota.value.costQuota <= 0) return 0
    return Math.min(100, Math.round((quota.value.costUsed / quota.value.costQuota) * 100))
  })

  async function loadQuota() {
    try {
      const { data } = await api.get<ApiResult<Quota>>('/usage/quota')
      quota.value = data.data
    } catch {
      ElMessage.error('读取配额失败')
    }
  }

  async function loadSummary() {
    try {
      const { data } = await api.get<ApiResult<UsageSummary>>('/usage/summary', {
        params: { days: 7 }
      })
      summary.value = data.data
    } catch {
      ElMessage.error('读取用量趋势失败')
    }
  }

  async function loadRecords() {
    loading.value = true
    try {
      const { data } = await api.get<ApiResult<PageResult<UsageRecord>>>('/usage/records', {
        params: { page: page.value, pageSize }
      })
      records.value = data.data.items
      total.value = data.data.total
    } catch {
      ElMessage.error('读取用量明细失败')
    } finally {
      loading.value = false
    }
  }

  async function loadAll() {
    await Promise.all([loadQuota(), loadSummary(), loadRecords()])
  }

  async function exportCsv() {
    try {
      const { data } = await api.get<Blob>('/usage/export', { responseType: 'blob' })
      const url = URL.createObjectURL(data)
      const link = document.createElement('a')
      link.href = url
      link.download = 'shiye-usage.csv'
      link.click()
      URL.revokeObjectURL(url)
    } catch {
      ElMessage.error('导出用量失败')
    }
  }

  return {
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
  }
}
