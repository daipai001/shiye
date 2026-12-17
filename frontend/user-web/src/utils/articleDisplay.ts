import type { Tag } from '../api/types'
import { formatUtcTime } from './time'

const statusText: Record<string, string> = {
  PENDING: '排队中',
  PARSING: '解析中',
  CHUNKING: '切片中',
  EMBEDDING: '向量化中',
  READY: '已索引',
  FAILED: '失败',
  RUNNING: '处理中',
  PAUSED: '已暂停',
  DONE: '已完成',
  CANCELLED: '已取消'
}

export function statusLabel(status: string) {
  return statusText[status] || status
}

export function badgeClass(status: string) {
  return `badge ${status.toLowerCase()}`
}

export function formatTime(value?: string | null) {
  return formatUtcTime(value)
}

export function tagStyle(tag: Tag) {
  if (!tag.color) {
    return {}
  }
  return {
    color: tag.color,
    borderColor: `${tag.color}55`,
    background: `${tag.color}14`
  }
}
