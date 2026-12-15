import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import api from '../api/client'
import { useTeamStore } from '../stores/teams'
import type {
  ApiResult,
  ArticleFolder,
  ArticleStats,
  ArticleSummary,
  BookmarkFolder,
  BookmarkImportSummary,
  PageResult,
  Tag
} from '../api/types'

const pageSize = 10

export function useLibraryData() {
  const teamStore = useTeamStore()
  const stats = ref<ArticleStats>({ total: 0, ready: 0, processing: 0, failed: 0 })
  const articles = ref<ArticleSummary[]>([])
  const total = ref(0)
  const page = ref(1)
  const q = ref('')
  const statusFilter = ref('')
  const tagFilter = ref('')
  const folderFilter = ref('')
  const teamFilter = ref('')
  const tags = ref<Tag[]>([])
  const folders = ref<BookmarkFolder[]>([])
  const teamTags = ref<Tag[]>([])
  const teamFolders = ref<ArticleFolder[]>([])
  const teamFolderToAdd = ref('')
  const loading = ref(false)
  const imports = ref<BookmarkImportSummary[]>([])

  async function loadStats() {
    try {
      const { data } = await api.get<ApiResult<ArticleStats>>('/articles/stats', {
        params: { teamId: teamFilter.value || undefined }
      })
      stats.value = data.data
    } catch {
      // 静默失败，列表仍可单独使用
    }
  }

  async function loadArticles() {
    loading.value = true
    try {
      const { data } = await api.get<ApiResult<PageResult<ArticleSummary>>>('/articles', {
        params: {
          page: page.value,
          pageSize,
          q: q.value.trim() || undefined,
          status: statusFilter.value || undefined,
          tagId: tagFilter.value || undefined,
          folderId: folderFilter.value || undefined,
          teamId: teamFilter.value || undefined
        }
      })
      articles.value = data.data.items
      total.value = data.data.total
    } catch {
      ElMessage.error('读取资料列表失败')
    } finally {
      loading.value = false
    }
  }

  async function loadImports() {
    try {
      const { data } = await api.get<ApiResult<PageResult<BookmarkImportSummary>>>(
        '/bookmark-imports?page=1&pageSize=3'
      )
      imports.value = data.data.items
    } catch {
      imports.value = []
    }
  }

  async function loadTags() {
    try {
      const { data } = await api.get<ApiResult<{ items: Tag[] }>>('/tags')
      tags.value = data.data.items
    } catch {
      tags.value = []
    }
  }

  async function loadFolders() {
    try {
      const { data } = await api.get<ApiResult<{ items: BookmarkFolder[] }>>('/bookmark-folders')
      folders.value = data.data.items
    } catch {
      folders.value = []
    }
  }

  async function loadAll() {
    await Promise.all([
      teamStore.load(),
      loadStats(),
      loadArticles(),
      loadImports(),
      loadTags(),
      loadFolders()
    ])
  }

  function applySearch() {
    page.value = 1
    loadArticles()
  }

  async function loadTeamTaxonomy(teamId: string | null = teamFilter.value) {
    if (!teamId) {
      teamTags.value = []
      teamFolders.value = []
      return
    }
    try {
      const [tagResponse, folderResponse] = await Promise.all([
        api.get<ApiResult<Tag[]>>(`/teams/${teamId}/tags`),
        api.get<ApiResult<ArticleFolder[]>>(`/teams/${teamId}/folders`)
      ])
      teamTags.value = tagResponse.data.data
      teamFolders.value = folderResponse.data.data
    } catch {
      teamTags.value = []
      teamFolders.value = []
    }
  }

  async function onTeamChange() {
    page.value = 1
    tagFilter.value = ''
    folderFilter.value = ''
    teamFolderToAdd.value = ''
    await loadTeamTaxonomy()
    await Promise.all([loadStats(), loadArticles()])
  }

  function folderOptionLabel(folder: BookmarkFolder | ArticleFolder) {
    return 'folderPath' in folder ? folder.folderPath : folder.path
  }

  function currentTeamRole() {
    return teamStore.teams.find((team) => team.id === teamFilter.value)?.myRole
  }

  function canDeleteArticle() {
    if (!teamFilter.value) return true
    return currentTeamRole() === 'OWNER' || currentTeamRole() === 'ADMIN'
  }

  return {
    pageSize,
    stats,
    articles,
    total,
    page,
    q,
    statusFilter,
    tagFilter,
    folderFilter,
    teamFilter,
    tags,
    folders,
    teamTags,
    teamFolders,
    teamFolderToAdd,
    loading,
    imports,
    loadStats,
    loadArticles,
    loadImports,
    loadTags,
    loadFolders,
    loadAll,
    applySearch,
    loadTeamTaxonomy,
    onTeamChange,
    folderOptionLabel,
    currentTeamRole,
    canDeleteArticle
  }
}
