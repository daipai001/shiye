<script setup lang="ts">
import type { ArticleChunk, ArticleDetail, ArticleFolder, Tag } from '../api/types'
import { badgeClass, statusLabel, tagStyle } from '../utils/articleDisplay'

defineProps<{
  detail: ArticleDetail | null
  chunks: ArticleChunk[]
  detailLoading: boolean
  teamFolders: ArticleFolder[]
  canDelete: boolean
}>()

const emit = defineEmits<{
  'add-tag': []
  'remove-tag': [tag: Tag]
  'add-team-folder': []
  'folder-click': [folder: ArticleFolder]
  delete: [article: ArticleDetail]
}>()

const open = defineModel<boolean>({ required: true })
const activeTab = defineModel<string>('activeTab', { required: true })
const newTag = defineModel<string>('newTag', { required: true })
const teamFolderToAdd = defineModel<string>('teamFolderToAdd', { required: true })
</script>

<template>
  <el-drawer v-model="open" size="640px" :title="detail?.title || '资料详情'">
    <div v-if="detailLoading" class="empty">正在加载详情…</div>
    <div v-else-if="detail" class="detail">
      <div class="detail-meta">
        <span>{{ detail.domain || '未知来源' }}</span>
        <a v-if="detail.url" :href="detail.url" target="_blank" rel="noopener noreferrer">
          {{ detail.url }}
        </a>
      </div>
      <div class="detail-badges">
        <span :class="badgeClass(detail.status)">{{ statusLabel(detail.status) }}</span>
        <span>{{ detail.wordCount }} 字</span>
        <span>{{ detail.chunkCount }} 个切片</span>
        <span>{{ detail.language || '-' }}</span>
        <span v-if="detail.author">{{ detail.author }}</span>
      </div>
      <p class="detail-summary">{{ detail.summary || '暂无摘要' }}</p>
      <div v-if="detail.tags?.length" class="tag-line detail-tags">
        <span
          v-for="tag in detail.tags"
          :key="tag.id"
          class="tag-chip removable"
          :style="tagStyle(tag)"
          @click="emit('remove-tag', tag)"
        >
          {{ tag.name }} <b>×</b>
        </span>
      </div>
      <div class="tag-editor">
        <el-input
          v-model="newTag"
          size="small"
          maxlength="64"
          placeholder="添加标签，例如 RAG"
          @keyup.enter="emit('add-tag')"
        />
        <el-button size="small" @click="emit('add-tag')">添加</el-button>
      </div>
      <div v-if="detail.folders?.length" class="folder-line detail-tags">
        <span
          v-for="folder in detail.folders"
          :key="folder.id"
          class="folder-chip"
          :class="{ removable: detail.teamId }"
          @click="emit('folder-click', folder)"
        >
          {{ folder.path }}<b v-if="detail.teamId"> ×</b>
        </span>
      </div>
      <div v-if="detail.teamId" class="team-folder-editor">
        <el-select v-model="teamFolderToAdd" size="small" placeholder="加入团队文件夹" clearable>
          <el-option
            v-for="folder in teamFolders"
            :key="folder.id"
            :label="folder.path"
            :value="folder.id"
          />
        </el-select>
        <el-button size="small" @click="emit('add-team-folder')">加入</el-button>
      </div>

      <el-tabs v-model="activeTab">
        <el-tab-pane label="正文" name="content">
          <pre class="content-text">{{ detail.contentText || '正文为空（抓取或解析失败）' }}</pre>
        </el-tab-pane>
        <el-tab-pane :label="`切片 ${chunks.length}`" name="chunks">
          <div v-if="chunks.length === 0" class="empty compact">暂无切片。</div>
          <div v-for="chunk in chunks" :key="chunk.id" class="chunk-card">
            <div class="chunk-head">
              #{{ chunk.chunkIndex }} · 字符 {{ chunk.charStart }}–{{ chunk.charEnd }} ·
              {{ chunk.tokenCount }} tokens · {{ chunk.embeddingModel }}
            </div>
            <p>{{ chunk.content }}</p>
          </div>
        </el-tab-pane>
      </el-tabs>

      <div class="detail-actions">
        <el-button v-if="canDelete" type="danger" plain @click="emit('delete', detail)">
          删除这篇资料
        </el-button>
      </div>
    </div>
  </el-drawer>
</template>

<style scoped src="../styles/library-shared.css"></style>
<style scoped src="./article-detail-drawer.css"></style>
