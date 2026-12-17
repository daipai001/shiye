export function formatCost(value?: number | null) {
  return `¥${Number(value || 0).toFixed(4)}`
}

export function sceneLabel(scene: string) {
  if (scene === 'CHAT') return '问答'
  if (scene === 'EMBEDDING') return '向量化'
  if (scene === 'SUMMARY') return '摘要'
  if (scene === 'RERANK') return '重排'
  return scene
}

export function sourceLabel(source: string) {
  if (source === 'WEB') return 'Web'
  if (source === 'EXTENSION') return '插件'
  if (source === 'ADMIN') return '管理后台'
  if (source === 'API') return 'API'
  return source
}
