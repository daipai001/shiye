import { computed, nextTick, ref, type Ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api from '../api/client'
import { streamChat } from '../api/chat'
import { useTeamStore } from '../stores/teams'
import type {
  ApiResult,
  ArticleSummary,
  BookmarkFolder,
  ChatCitation,
  ChatMessage,
  Conversation,
  PageResult,
  Quota,
  Tag,
  TeamFolderOption,
  TeamTagOption
} from '../api/types'

type ScopeType =
  'ALL' | 'ARTICLE' | 'FOLDER' | 'TAG' | 'GENERAL' | 'TEAM' | 'TEAM_TAG' | 'TEAM_FOLDER'

const SCOPE_TYPES: ScopeType[] = [
  'ALL',
  'ARTICLE',
  'FOLDER',
  'TAG',
  'GENERAL',
  'TEAM',
  'TEAM_TAG',
  'TEAM_FOLDER'
]

export function useChatView(messagesBoxRef?: Ref<HTMLElement | null>) {
  const teamStore = useTeamStore()
  const conversations = ref<Conversation[]>([])
  const currentId = ref<string | null>(null)
  const messages = ref<ChatMessage[]>([])
  const draft = ref('')
  const loadingConversations = ref(false)
  const loadingMessages = ref(false)
  const streaming = ref(false)
  const quota = ref<Quota | null>(null)
  const messagesBox = messagesBoxRef ?? ref<HTMLElement | null>(null)
  let abortController: AbortController | null = null
  const activeRequestId = ref<string | null>(null)
  const scopeType = ref<ScopeType>('ALL')
  const scopeId = ref('')
  const folders = ref<BookmarkFolder[]>([])
  const tags = ref<Tag[]>([])
  const teamTags = ref<TeamTagOption[]>([])
  const teamFolders = ref<TeamFolderOption[]>([])
  const articles = ref<ArticleSummary[]>([])
  const articleLoading = ref(false)

  const currentTitle = computed(() => {
    const current = conversations.value.find((item) => item.id === currentId.value)
    return current?.title || '新对话'
  })

  const tokenPercent = computed(() => {
    if (!quota.value || quota.value.tokenQuota <= 0) return 0
    return Math.min(100, Math.round((quota.value.tokensUsed / quota.value.tokenQuota) * 100))
  })

  const costPercent = computed(() => {
    if (!quota.value || quota.value.costQuota <= 0) return 0
    return Math.min(100, Math.round((quota.value.costUsed / quota.value.costQuota) * 100))
  })

  function formatCost(value?: number | null) {
    return `¥${Number(value || 0).toFixed(4)}`
  }

  async function loadQuota() {
    try {
      const { data } = await api.get<ApiResult<Quota>>('/usage/quota')
      quota.value = data.data
    } catch {
      quota.value = null
    }
  }

  async function loadConversations() {
    loadingConversations.value = true
    try {
      const { data } = await api.get<ApiResult<PageResult<Conversation>>>(
        '/conversations?page=1&pageSize=30'
      )
      conversations.value = data.data.items
    } catch {
      conversations.value = []
    } finally {
      loadingConversations.value = false
    }
  }

  async function loadScopes() {
    try {
      const [folderResponse, tagResponse, taxonomyResponse] = await Promise.all([
        api.get<ApiResult<{ items: BookmarkFolder[] }>>('/bookmark-folders'),
        api.get<ApiResult<{ items: Tag[] }>>('/tags'),
        api.get<ApiResult<{ tags: TeamTagOption[]; folders: TeamFolderOption[] }>>(
          '/teams/taxonomy'
        ),
        teamStore.load()
      ])
      folders.value = folderResponse.data.data.items
      tags.value = tagResponse.data.data.items
      teamTags.value = taxonomyResponse.data.data.tags
      teamFolders.value = taxonomyResponse.data.data.folders
    } catch {
      folders.value = []
      tags.value = []
      teamTags.value = []
      teamFolders.value = []
    }
    await searchArticles('')
  }

  async function searchArticles(query: string) {
    articleLoading.value = true
    try {
      const { data } = await api.get<ApiResult<PageResult<ArticleSummary>>>('/articles', {
        params: {
          page: 1,
          pageSize: 50,
          status: 'READY',
          q: query.trim() || undefined
        }
      })
      articles.value = data.data.items
    } catch {
      articles.value = []
    } finally {
      articleLoading.value = false
    }
  }

  async function ensureArticleOption(articleId: string) {
    if (!articleId || articles.value.some((article) => article.id === articleId)) {
      return
    }
    try {
      const { data } = await api.get<ApiResult<ArticleSummary>>(`/articles/${articleId}`)
      articles.value = [data.data, ...articles.value]
    } catch {
      // 资料被删除时保留空选择，由用户重新选择
    }
  }

  async function selectConversation(conversation: Conversation) {
    if (streaming.value) return
    currentId.value = conversation.id
    const type = conversation.scopeType as ScopeType
    scopeType.value = SCOPE_TYPES.includes(type) ? type : 'ALL'
    scopeId.value = conversation.scopeId || ''
    if (scopeType.value === 'ARTICLE') {
      await ensureArticleOption(scopeId.value)
    }
    loadingMessages.value = true
    try {
      const { data } = await api.get<ApiResult<PageResult<ChatMessage>>>(
        `/conversations/${conversation.id}/messages`,
        { params: { page: 1, pageSize: 100, order: 'asc' } }
      )
      messages.value = data.data.items
      await scrollToBottom()
    } catch {
      ElMessage.error('读取会话消息失败')
    } finally {
      loadingMessages.value = false
    }
  }

  function onScopeChange() {
    scopeId.value = ''
    currentId.value = null
    messages.value = []
  }

  function newConversation() {
    if (streaming.value) {
      abortController?.abort()
    }
    currentId.value = null
    messages.value = []
    draft.value = ''
  }

  async function deleteConversation(conversation: Conversation) {
    try {
      await ElMessageBox.confirm(`删除会话「${conversation.title}」？`, '删除会话', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning'
      })
    } catch {
      return
    }
    try {
      await api.delete(`/conversations/${conversation.id}`)
      if (currentId.value === conversation.id) {
        newConversation()
      }
      await loadConversations()
    } catch {
      ElMessage.error('删除会话失败')
    }
  }

  async function scrollToBottom() {
    await nextTick()
    const box = messagesBox.value
    if (box) {
      box.scrollTop = box.scrollHeight
    }
  }

  function applySuggestion(text: string) {
    draft.value = text
    void send()
  }

  async function send() {
    const question = draft.value.trim()
    if (!question || streaming.value) return
    if (question.length > 4000) {
      ElMessage.warning('问题最多 4000 字')
      return
    }
    if (scopeType.value !== 'ALL' && scopeType.value !== 'GENERAL' && !scopeId.value) {
      ElMessage.warning('请选择问答范围')
      return
    }

    draft.value = ''
    const userMessage: ChatMessage = {
      id: `local-user-${Date.now()}`,
      role: 'USER',
      content: question,
      status: 'SUCCESS',
      promptTokens: 0,
      completionTokens: 0,
      citations: []
    }
    messages.value.push(userMessage, {
      id: `local-assistant-${Date.now()}`,
      role: 'ASSISTANT',
      content: '',
      status: 'SUCCESS',
      promptTokens: 0,
      completionTokens: 0,
      citations: [],
      streaming: true
    })
    const assistant = messages.value[messages.value.length - 1]
    streaming.value = true
    abortController = new AbortController()
    await scrollToBottom()

    await streamChat(
      {
        conversationId: currentId.value,
        scope: {
          type: scopeType.value,
          id: scopeType.value === 'ALL' || scopeType.value === 'GENERAL' ? null : scopeId.value
        },
        question
      },
      {
        onMeta: (meta) => {
          activeRequestId.value = meta.requestId
          currentId.value = meta.conversationId
          assistant.id = meta.messageId
          void scrollToBottom()
        },
        onDelta: (text) => {
          assistant.content += text
          void scrollToBottom()
        },
        onCitation: (citation: ChatCitation) => {
          assistant.citations.push(citation)
          void scrollToBottom()
        },
        onUsage: (usage) => {
          assistant.promptTokens = usage.promptTokens
          assistant.completionTokens = usage.completionTokens
          if (quota.value) {
            quota.value.tokensUsed += usage.totalTokens
            quota.value.tokenRemaining = Math.max(
              0,
              quota.value.tokenQuota - quota.value.tokensUsed
            )
            quota.value.costUsed += usage.cost
            quota.value.costRemaining = Math.max(0, quota.value.costQuota - quota.value.costUsed)
          }
        },
        onDone: () => {
          assistant.streaming = false
        },
        onError: (error) => {
          assistant.streaming = false
          assistant.status = 'FAILED'
          if (!assistant.content) {
            assistant.content = error.message || '回答失败，请稍后重试'
          } else {
            assistant.content += `\n\n[回答中断：${error.message}]`
          }
          ElMessage.error(error.message || '回答失败')
        }
      },
      abortController.signal
    )

    assistant.streaming = false
    streaming.value = false
    activeRequestId.value = null
    abortController = null
    await Promise.all([loadConversations(), loadQuota()])
    await scrollToBottom()
  }

  async function stopStreaming() {
    const requestId = activeRequestId.value
    if (requestId) {
      try {
        await api.post(`/chat/${requestId}/cancel`)
      } catch {
        // 本地中断仍然生效
      }
    }
    abortController?.abort()
    activeRequestId.value = null
    streaming.value = false
  }

  async function submitFeedback(message: ChatMessage, rating: 'UP' | 'DOWN') {
    if (!message.id || message.id.startsWith('local-') || message.streaming) {
      return
    }
    try {
      await api.post(`/messages/${message.id}/feedback`, { rating })
      message.feedback = rating
      ElMessage.success('感谢反馈')
    } catch {
      ElMessage.error('提交反馈失败')
    }
  }

  function abort() {
    abortController?.abort()
  }

  return {
    teamStore,
    conversations,
    currentId,
    messages,
    draft,
    loadingConversations,
    loadingMessages,
    streaming,
    quota,
    messagesBox,
    scopeType,
    scopeId,
    folders,
    tags,
    teamTags,
    teamFolders,
    articles,
    articleLoading,
    currentTitle,
    tokenPercent,
    costPercent,
    formatCost,
    loadQuota,
    loadConversations,
    loadScopes,
    searchArticles,
    selectConversation,
    onScopeChange,
    newConversation,
    deleteConversation,
    applySuggestion,
    send,
    stopStreaming,
    submitFeedback,
    abort
  }
}
