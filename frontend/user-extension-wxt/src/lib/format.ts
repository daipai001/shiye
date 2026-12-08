export function formatDate(value?: string | null): string {
  if (!value) return '';
  const text = String(value);
  const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(text);
  const date = new Date(hasZone ? text : `${text}Z`);
  if (Number.isNaN(date.getTime())) return text.replace('T', ' ').slice(0, 16);
  return date.toLocaleString('zh-CN', { hour12: false });
}

export function formatNumber(value: number): string {
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(1)}m`;
  if (value >= 1_000) return `${(value / 1_000).toFixed(1)}k`;
  return String(value);
}

export function formatCost(value?: number): string {
  return `¥${Number(value || 0).toFixed(4)}`;
}

export function statusLabel(status: string): string {
  const labels: Record<string, string> = {
    PENDING: '排队中',
    RUNNING: '导入中',
    PAUSED: '已暂停',
    DONE: '已完成',
    COMPLETED: '已完成',
    FAILED: '失败',
    CANCELLED: '已取消',
    SUCCESS: '成功',
    SKIPPED: '跳过',
    READY: '就绪',
  };
  return labels[status] || status;
}

export function statusTone(status: string): string {
  if (['DONE', 'COMPLETED', 'SUCCESS', 'READY'].includes(status)) return 'ok';
  if (['FAILED', 'CANCELLED'].includes(status)) return 'bad';
  if (['PENDING', 'RUNNING', 'PAUSED'].includes(status)) return 'busy';
  return '';
}
