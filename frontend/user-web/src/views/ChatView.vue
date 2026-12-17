<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useChatView } from '../composables/useChatView'

const messagesBox = ref<HTMLElement | null>(null)
const {
  teamStore,
  conversations,
  currentId,
  messages,
  draft,
  loadingConversations,
  loadingMessages,
  streaming,
  quota,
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
} = useChatView(messagesBox)

onMounted(async () => {
  await Promise.all([loadConversations(), loadQuota(), loadScopes()])
})

onBeforeUnmount(() => {
  abort()
})
</script>

<template>
  <div class="page chat-page">
    <div class="page-head">
      <div>
        <h1>问答</h1>
        <p>基于你收藏的资料回答，并附带原文引用。</p>
      </div>
      <el-button type="primary" @click="newConversation">新对话</el-button>
    </div>

    <div class="chat-shell">
      <aside class="conversation-side">
        <div class="side-label">会话</div>
        <div v-if="loadingConversations" class="side-empty">加载中…</div>
        <div v-else-if="conversations.length === 0" class="side-empty">
          还没有会话，直接在右侧提问即可。
        </div>
        <button
          v-for="conversation in conversations"
          :key="conversation.id"
          type="button"
          class="conversation-item"
          :class="{ active: conversation.id === currentId }"
          @click="selectConversation(conversation)"
        >
          <span class="conv-title">{{ conversation.title }}</span>
          <span class="conv-last">{{ conversation.lastMessage || '暂无消息' }}</span>
          <span class="conv-delete" title="删除会话" @click.stop="deleteConversation(conversation)">
            ×
          </span>
        </button>
      </aside>

      <section class="chat-main">
        <header class="chat-top">
          <div class="chat-title">
            <strong>{{ currentTitle }}</strong>
            <span>全部资料 · DeepSeek</span>
          </div>
          <div v-if="quota" class="quota">
            <div class="quota-line">
              <span>Tokens</span>
              <b
                >{{ quota.tokensUsed.toLocaleString() }} /
                {{ quota.tokenQuota.toLocaleString() }}</b
              >
            </div>
            <div class="quota-bar"><i :style="{ width: `${tokenPercent}%` }" /></div>
            <div class="quota-line">
              <span>成本</span>
              <b>{{ formatCost(quota.costUsed) }} / {{ formatCost(quota.costQuota) }}</b>
            </div>
            <div class="quota-bar"><i :style="{ width: `${costPercent}%` }" /></div>
          </div>
        </header>

        <div class="scope-bar">
          <span class="scope-label">问答范围</span>
          <el-select
            v-model="scopeType"
            size="small"
            style="width: 120px"
            :disabled="streaming"
            @change="onScopeChange"
          >
            <el-option label="全部资料" value="ALL" />
            <el-option label="单篇资料" value="ARTICLE" />
            <el-option label="按文件夹" value="FOLDER" />
            <el-option label="按标签" value="TAG" />
            <el-option label="团队资料库" value="TEAM" />
            <el-option label="团队标签" value="TEAM_TAG" />
            <el-option label="团队文件夹" value="TEAM_FOLDER" />
            <el-option label="通用问答" value="GENERAL" />
          </el-select>
          <el-select
            v-if="scopeType === 'ARTICLE'"
            v-model="scopeId"
            size="small"
            filterable
            remote
            :remote-method="searchArticles"
            :loading="articleLoading"
            placeholder="搜索资料标题"
            style="width: 260px"
            :disabled="streaming"
          >
            <el-option
              v-for="article in articles"
              :key="article.id"
              :label="article.title"
              :value="article.id"
            />
          </el-select>
          <el-select
            v-if="scopeType === 'FOLDER'"
            v-model="scopeId"
            size="small"
            filterable
            placeholder="选择文件夹"
            style="width: 220px"
            :disabled="streaming"
          >
            <el-option
              v-for="folder in folders"
              :key="folder.id"
              :label="folder.folderPath"
              :value="folder.id"
            />
          </el-select>
          <el-select
            v-if="scopeType === 'TAG'"
            v-model="scopeId"
            size="small"
            filterable
            placeholder="选择标签"
            style="width: 180px"
            :disabled="streaming"
          >
            <el-option v-for="tag in tags" :key="tag.id" :label="tag.name" :value="tag.id" />
          </el-select>
          <el-select
            v-if="scopeType === 'TEAM'"
            v-model="scopeId"
            size="small"
            filterable
            placeholder="选择团队"
            style="width: 180px"
            :disabled="streaming"
          >
            <el-option
              v-for="team in teamStore.teams"
              :key="team.id"
              :label="team.name"
              :value="team.id"
            />
          </el-select>
          <el-select
            v-if="scopeType === 'TEAM_TAG'"
            v-model="scopeId"
            size="small"
            filterable
            placeholder="选择团队标签"
            style="width: 240px"
            :disabled="streaming"
          >
            <el-option
              v-for="tag in teamTags"
              :key="tag.id"
              :label="`${tag.teamName} · ${tag.name}`"
              :value="tag.id"
            />
          </el-select>
          <el-select
            v-if="scopeType === 'TEAM_FOLDER'"
            v-model="scopeId"
            size="small"
            filterable
            placeholder="选择团队文件夹"
            style="width: 240px"
            :disabled="streaming"
          >
            <el-option
              v-for="folder in teamFolders"
              :key="folder.id"
              :label="`${folder.teamName} · ${folder.name}`"
              :value="folder.id"
            />
          </el-select>
        </div>

        <div ref="messagesBox" class="messages">
          <div v-if="loadingMessages" class="chat-empty">正在加载消息…</div>
          <div v-else-if="messages.length === 0" class="chat-empty">
            <div class="empty-title">问点什么？</div>
            <p>回答只基于你资料库里的内容，并尽量给出引用。没有命中时会明确告诉你。</p>
            <div class="suggestions">
              <button
                type="button"
                @click="applySuggestion('我收藏的资料里，RAG 切片一般建议多大？')"
              >
                RAG 切片一般建议多大？
              </button>
              <button
                type="button"
                @click="applySuggestion('帮我总结一下收藏里关于中文长文档切片的内容。')"
              >
                总结中文长文档的切片建议
              </button>
              <button type="button" @click="applySuggestion('资料库里有哪些关于向量检索的内容？')">
                资料库里有哪些向量检索内容？
              </button>
            </div>
          </div>

          <div
            v-for="message in messages"
            :key="message.id"
            class="message-row"
            :class="message.role.toLowerCase()"
          >
            <div class="message-label">{{ message.role === 'USER' ? '你' : '拾页' }}</div>
            <div class="bubble">
              <div v-if="message.content" class="message-content">{{ message.content }}</div>
              <div v-else-if="message.streaming" class="message-content muted">正在思考…</div>
              <span v-if="message.streaming" class="cursor">▍</span>

              <div
                v-if="message.citations.length && !message.content.includes('没有找到相关内容')"
                class="citations"
              >
                <div
                  v-for="citation in message.citations"
                  :key="`${message.id}-${citation.rank}`"
                  class="citation-card"
                >
                  <div class="citation-head">
                    <span class="citation-rank">[{{ citation.rank }}]</span>
                    <span class="citation-title">{{ citation.title || '未命名资料' }}</span>
                    <span class="citation-score">{{ citation.score.toFixed(3) }}</span>
                  </div>
                  <p class="citation-quote">{{ citation.quote }}</p>
                  <div class="citation-foot">
                    字符 {{ citation.charStart }}–{{ citation.charEnd }}
                  </div>
                </div>
              </div>

              <div
                v-if="
                  message.role === 'ASSISTANT' &&
                  !message.streaming &&
                  message.content &&
                  !message.id.startsWith('local-')
                "
                class="feedback"
              >
                <button
                  type="button"
                  :class="{ active: message.feedback === 'UP' }"
                  title="有帮助"
                  @click="submitFeedback(message, 'UP')"
                >
                  👍
                </button>
                <button
                  type="button"
                  :class="{ active: message.feedback === 'DOWN' }"
                  title="没帮助"
                  @click="submitFeedback(message, 'DOWN')"
                >
                  👎
                </button>
              </div>
            </div>
          </div>
        </div>

        <footer class="composer">
          <textarea
            v-model="draft"
            class="composer-input"
            rows="2"
            maxlength="4000"
            placeholder="输入问题，Enter 发送，Shift+Enter 换行"
            :disabled="streaming"
            @keydown.enter.exact.prevent="send"
          />
          <button v-if="streaming" type="button" class="stop-button" @click="stopStreaming">
            停止
          </button>
          <button
            type="button"
            class="send-button"
            :disabled="streaming || !draft.trim()"
            @click="send"
          >
            {{ streaming ? '回答中…' : '发送' }}
          </button>
          <p class="composer-hint">
            回答仅基于你选择的资料/团队范围，不保证覆盖所有内容；引用可回资料库查看原文。
          </p>
        </footer>
      </section>
    </div>
  </div>
</template>

<style scoped src="./chat-view.css"></style>
