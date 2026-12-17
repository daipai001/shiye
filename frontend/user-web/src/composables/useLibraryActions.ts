import { ref, type Ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api from '../api/client'
import { useTeamStore } from '../stores/teams'
import { formatUtcTime } from '../utils/time'
import type {
  ApiResult,
  ArticleChunk,
  ArticleDetail,
  ArticleFolder,
  ArticleSummary,
  ArticleUploadResponse,
  PageResult,
  Tag
} from '../api/types'

interface LibraryActionsContext {
  loadStats: () => Promise<void>
  loadArticles: () => Promise<void>
  loadTags: () => Promise<void>
  loadTeamTaxonomy: (teamId?: string | null) => Promise<void>
  teamFilter: Ref<string>
  tagFilter: Ref<string>
  tags: Ref<Tag[]>
  teamFolderToAdd: Ref<string>
}

interface UploadInputRefs {
  uploadInput: Ref<HTMLInputElement | null>
  folderUploadInput: Ref<HTMLInputElement | null>
}

export function useLibraryActions(library: LibraryActionsContext, inputs: UploadInputRefs) {
  const teamStore = useTeamStore()
  const { uploadInput, folderUploadInput } = inputs
  const {
    loadStats,
    loadArticles,
    loadTags,
    loadTeamTaxonomy,
    teamFilter,
    tagFilter,
    tags,
    teamFolderToAdd
  } = library

  const uploading = ref(false)

  const folderUploading = ref(false)

  const drawer = ref(false)
  const detail = ref<ArticleDetail | null>(null)
  const chunks = ref<ArticleChunk[]>([])
  const detailLoading = ref(false)
  const activeTab = ref('content')
  const newTag = ref('')
  const tagDialog = ref(false)
  const tagDrafts = ref<Array<{ id: string; name: string; color: string; count: number }>>([])
  const savingTagIds = ref<string[]>([])

  const shareDialog = ref(false)
  const shareArticle = ref<ArticleSummary | null>(null)
  const shareTeamId = ref('')
  const sharing = ref(false)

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

  function statusLabel(status: string) {
    return statusText[status] || status
  }

  function badgeClass(status: string) {
    return `badge ${status.toLowerCase()}`
  }

  function formatTime(value?: string | null) {
    return formatUtcTime(value)
  }

  function tagStyle(tag: Tag) {
    if (!tag.color) {
      return {}
    }
    return {
      color: tag.color,
      borderColor: `${tag.color}55`,
      background: `${tag.color}14`
    }
  }

  function openShare(article: ArticleSummary) {
    shareArticle.value = article
    shareTeamId.value = teamStore.teams[0]?.id || ''
    shareDialog.value = true
  }

  async function submitShare() {
    if (!shareArticle.value || !shareTeamId.value) {
      ElMessage.warning('请选择团队')
      return
    }
    sharing.value = true
    try {
      await api.post(`/articles/${shareArticle.value.id}/share`, {
        teamId: shareTeamId.value
      })
      ElMessage.success('已共享到团队')
      shareDialog.value = false
      await Promise.all([loadStats(), loadArticles()])
      if (drawer.value && detail.value) {
        await reloadDetail(detail.value.id)
      }
    } catch {
      ElMessage.error('共享失败，资料可能已经共享到其他团队')
    } finally {
      sharing.value = false
    }
  }

  async function unshareArticle(article: ArticleSummary) {
    try {
      await ElMessageBox.confirm(
        `取消《${article.title}》在团队中的共享？团队成员将不能再检索这篇资料。`,
        '取消共享',
        { confirmButtonText: '取消共享', cancelButtonText: '返回', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.delete(`/articles/${article.id}/share`)
      ElMessage.success('已取消共享')
      await Promise.all([loadStats(), loadArticles()])
      if (drawer.value && detail.value) {
        await reloadDetail(detail.value.id)
      }
    } catch {
      ElMessage.error('取消共享失败')
    }
  }

  function chooseUpload() {
    uploadInput.value?.click()
  }

  function chooseFolderUpload() {
    folderUploadInput.value?.click()
  }

  async function handleFolderUpload(event: Event) {
    const input = event.target as HTMLInputElement
    const files = Array.from(input.files || [])
      .filter((file) => /\.(md|markdown|txt|pdf)$/i.test(file.name))
      .slice(0, 100)
    if (files.length === 0) {
      ElMessage.warning('文件夹里没有可导入的 Markdown、TXT 或 PDF')
      input.value = ''
      return
    }
    folderUploading.value = true
    let success = 0
    let duplicate = 0
    let failed = 0
    try {
      for (const file of files) {
        if (file.size > 20 * 1024 * 1024) {
          failed += 1
          continue
        }
        const formData = new FormData()
        formData.append('file', file)
        try {
          const { data } = await api.post<ApiResult<ArticleUploadResponse>>(
            '/articles/upload',
            formData,
            { timeout: 180000 }
          )
          if (data.data.duplicate) {
            duplicate += 1
          } else {
            success += 1
          }
        } catch {
          failed += 1
        }
      }
      ElMessage.success(`文件夹导入完成：新增 ${success}，重复 ${duplicate}，失败 ${failed}`)
      await Promise.all([loadStats(), loadArticles()])
    } finally {
      folderUploading.value = false
      input.value = ''
    }
  }

  async function handleUpload(event: Event) {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) {
      return
    }
    if (file.size > 20 * 1024 * 1024) {
      ElMessage.error('文件不能超过 20MB')
      input.value = ''
      return
    }
    uploading.value = true
    try {
      const formData = new FormData()
      formData.append('file', file)
      const { data } = await api.post<ApiResult<ArticleUploadResponse>>(
        '/articles/upload',
        formData,
        { timeout: 180000 }
      )
      ElMessage.success(data.data.duplicate ? '这篇资料已经存在' : '已上传，正在解析、切片和向量化')
      await Promise.all([loadStats(), loadArticles()])
    } catch {
      ElMessage.error('上传失败，请检查文件类型或稍后再试')
    } finally {
      uploading.value = false
      input.value = ''
    }
  }

  async function reloadDetail(articleId: string) {
    const { data } = await api.get<ApiResult<ArticleDetail>>(`/articles/${articleId}`)
    detail.value = data.data
  }

  async function openArticle(article: ArticleSummary) {
    drawer.value = true
    detail.value = null
    chunks.value = []
    activeTab.value = 'content'
    detailLoading.value = true
    try {
      const [detailResponse, chunkResponse] = await Promise.all([
        api.get<ApiResult<ArticleDetail>>(`/articles/${article.id}`),
        api.get<ApiResult<PageResult<ArticleChunk>>>(`/articles/${article.id}/chunks`, {
          params: { page: 1, pageSize: 100 }
        })
      ])
      detail.value = detailResponse.data.data
      chunks.value = chunkResponse.data.data.items
      if (detail.value.teamId && detail.value.teamId !== teamFilter.value) {
        await loadTeamTaxonomy(detail.value.teamId)
      }
    } catch {
      ElMessage.error('读取资料详情失败')
    } finally {
      detailLoading.value = false
    }
  }

  async function addTag() {
    if (!detail.value) {
      return
    }
    const name = newTag.value.trim()
    if (!name) {
      return
    }
    try {
      if (detail.value.teamId) {
        await api.post(`/articles/${detail.value.id}/team-tags`, { name })
        await Promise.all([openArticle(detail.value), loadTeamTaxonomy(), loadArticles()])
      } else {
        await api.post(`/articles/${detail.value.id}/tags`, { name })
        await Promise.all([openArticle(detail.value), loadTags(), loadArticles()])
      }
      newTag.value = ''
    } catch {
      ElMessage.error('添加标签失败')
    }
  }

  async function removeTag(tag: Tag) {
    if (!detail.value) {
      return
    }
    try {
      if (detail.value.teamId) {
        await api.delete(`/articles/${detail.value.id}/team-tags/${tag.id}`)
        await Promise.all([openArticle(detail.value), loadTeamTaxonomy(), loadArticles()])
      } else {
        await api.delete(`/articles/${detail.value.id}/tags/${tag.id}`)
        await Promise.all([openArticle(detail.value), loadTags(), loadArticles()])
      }
    } catch {
      ElMessage.error('移除标签失败')
    }
  }

  async function addTeamFolder() {
    if (!detail.value || !teamFolderToAdd.value) {
      ElMessage.warning('请选择团队文件夹')
      return
    }
    try {
      await api.post(`/articles/${detail.value.id}/team-folders`, {
        folderId: teamFolderToAdd.value
      })
      teamFolderToAdd.value = ''
      await Promise.all([openArticle(detail.value), loadTeamTaxonomy(), loadArticles()])
    } catch {
      ElMessage.error('加入团队文件夹失败')
    }
  }

  async function removeTeamFolder(folder: ArticleFolder) {
    if (!detail.value) {
      return
    }
    try {
      await api.delete(`/articles/${detail.value.id}/team-folders/${folder.id}`)
      await Promise.all([openArticle(detail.value), loadTeamTaxonomy(), loadArticles()])
    } catch {
      ElMessage.error('移出团队文件夹失败')
    }
  }

  function onFolderClick(folder: ArticleFolder) {
    if (detail.value?.teamId) {
      void removeTeamFolder(folder)
    }
  }

  function openTagManager() {
    tagDrafts.value = tags.value.map((tag) => ({
      id: tag.id,
      name: tag.name,
      color: tag.color || '#6b7280',
      count: tag.articleCount || 0
    }))
    tagDialog.value = true
  }

  function isSavingTag(tagId: string) {
    return savingTagIds.value.includes(tagId)
  }

  async function saveTag(tag: { id: string; name: string; color: string }) {
    const name = tag.name.trim()
    if (!name) {
      ElMessage.warning('标签名不能为空')
      return
    }
    savingTagIds.value = [...savingTagIds.value, tag.id]
    try {
      await api.patch(`/tags/${tag.id}`, { name, color: tag.color })
      tag.name = name
      ElMessage.success('标签已更新')
      await Promise.all([loadTags(), loadArticles()])
      if (detail.value) {
        await openArticle(detail.value)
      }
    } catch {
      ElMessage.error('更新标签失败')
    } finally {
      savingTagIds.value = savingTagIds.value.filter((id) => id !== tag.id)
    }
  }

  async function deleteTag(tag: { id: string; name: string; count: number }) {
    try {
      await ElMessageBox.confirm(
        `删除标签「${tag.name}」？${tag.count > 0 ? `它会从 ${tag.count} 篇资料上移除。` : ''}`,
        '删除标签',
        { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    savingTagIds.value = [...savingTagIds.value, tag.id]
    try {
      await api.delete(`/tags/${tag.id}`)
      if (tagFilter.value === tag.id) {
        tagFilter.value = ''
      }
      tagDrafts.value = tagDrafts.value.filter((item) => item.id !== tag.id)
      ElMessage.success('标签已删除')
      await Promise.all([loadTags(), loadArticles()])
      if (detail.value) {
        await openArticle(detail.value)
      }
    } catch {
      ElMessage.error('删除标签失败')
    } finally {
      savingTagIds.value = savingTagIds.value.filter((id) => id !== tag.id)
    }
  }

  async function deleteArticle(article: ArticleSummary) {
    try {
      await ElMessageBox.confirm(
        `删除《${article.title}》？正文、切片和向量都会清理。`,
        '删除资料',
        {
          confirmButtonText: '删除',
          cancelButtonText: '取消',
          type: 'warning'
        }
      )
    } catch {
      return
    }
    try {
      await api.delete(`/articles/${article.id}`)
      ElMessage.success('已删除')
      drawer.value = false
      await Promise.all([loadStats(), loadArticles()])
    } catch {
      ElMessage.error('删除失败')
    }
  }

  return {
    uploading,
    folderUploading,
    drawer,
    detail,
    chunks,
    detailLoading,
    activeTab,
    newTag,
    tagDialog,
    tagDrafts,
    savingTagIds,
    shareDialog,
    shareArticle,
    shareTeamId,
    sharing,
    statusLabel,
    badgeClass,
    formatTime,
    tagStyle,
    openShare,
    submitShare,
    unshareArticle,
    chooseUpload,
    chooseFolderUpload,
    handleFolderUpload,
    handleUpload,
    openArticle,
    addTag,
    removeTag,
    addTeamFolder,
    removeTeamFolder,
    onFolderClick,
    openTagManager,
    isSavingTag,
    saveTag,
    deleteTag,
    deleteArticle
  }
}
