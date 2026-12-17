<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useTeamStore } from '../stores/teams'
import { useLibraryActions } from '../composables/useLibraryActions'
import { useLibraryData } from '../composables/useLibraryData'

const router = useRouter()
const teamStore = useTeamStore()
const uploadInput = ref<HTMLInputElement | null>(null)
const folderUploadInput = ref<HTMLInputElement | null>(null)

const libraryData = useLibraryData()
const {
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
  loadArticles,
  loadImports,
  loadAll,
  applySearch,
  onTeamChange,
  folderOptionLabel,
  canDeleteArticle
} = libraryData

const {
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
  shareDialog,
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
  onFolderClick,
  openTagManager,
  isSavingTag,
  saveTag,
  deleteTag,
  deleteArticle
} = useLibraryActions(libraryData, { uploadInput, folderUploadInput })

onMounted(loadAll)
</script>

<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h1>资料库</h1>
        <p>收藏的网页会在这里变成可检索的资料：抓正文、切片、向量化。</p>
      </div>
      <div class="page-actions">
        <template v-if="!teamFilter">
          <el-button text @click="openTagManager">标签管理</el-button>
          <input
            ref="uploadInput"
            type="file"
            accept=".md,.markdown,.txt,.pdf"
            class="file-input"
            @change="handleUpload"
          />
          <input
            ref="folderUploadInput"
            type="file"
            accept=".md,.markdown,.txt,.pdf"
            class="file-input"
            webkitdirectory
            multiple
            @change="handleFolderUpload"
          />
          <el-button :loading="uploading" @click="chooseUpload">上传资料</el-button>
          <el-button :loading="folderUploading" @click="chooseFolderUpload">导入文件夹</el-button>
          <el-button type="primary" @click="router.push('/plugin')">导入书签</el-button>
        </template>
      </div>
    </div>

    <div class="stats-grid">
      <div class="stat-card">
        <b>{{ stats.total }}</b><span>资料总数</span>
      </div>
      <div class="stat-card">
        <b>{{ stats.ready }}</b><span>已索引</span>
      </div>
      <div class="stat-card">
        <b>{{ stats.processing }}</b><span>处理中</span>
      </div>
      <div class="stat-card">
        <b>{{ stats.failed }}</b><span>失败</span>
      </div>
    </div>

    <section class="panel">
      <div class="panel-head">
        <div>
          <div class="eyebrow">ARTICLES</div>
          <h2>资料</h2>
        </div>
        <div class="filters">
          <el-select
            v-model="teamFilter"
            class="folder-select"
            placeholder="个人资料"
            @change="onTeamChange"
          >
            <el-option label="个人资料" value="" />
            <el-option
              v-for="team in teamStore.teams"
              :key="team.id"
              :label="`团队：${team.name}`"
              :value="team.id"
            />
          </el-select>
          <el-input
            v-model="q"
            class="search"
            placeholder="搜索标题 / 摘要"
            clearable
            @keyup.enter="applySearch"
            @clear="applySearch"
          />
          <el-select
            v-model="statusFilter"
            class="status-select"
            placeholder="全部状态"
            clearable
            @change="applySearch"
          >
            <el-option label="排队中" value="PENDING" />
            <el-option label="解析中" value="PARSING" />
            <el-option label="切片中" value="CHUNKING" />
            <el-option label="向量化中" value="EMBEDDING" />
            <el-option label="已索引" value="READY" />
            <el-option label="失败" value="FAILED" />
          </el-select>
          <el-select
            v-model="tagFilter"
            class="status-select"
            :placeholder="teamFilter ? '全部团队标签' : '全部标签'"
            clearable
            filterable
            @change="applySearch"
          >
            <el-option
              v-for="tag in teamFilter ? teamTags : tags"
              :key="tag.id"
              :label="`${tag.name} (${tag.articleCount || 0})`"
              :value="tag.id"
            />
          </el-select>
          <el-select
            v-model="folderFilter"
            class="folder-select"
            :placeholder="teamFilter ? '全部团队文件夹' : '全部文件夹'"
            clearable
            filterable
            @change="applySearch"
          >
            <el-option
              v-for="folder in teamFilter ? teamFolders : folders"
              :key="folder.id"
              :label="folderOptionLabel(folder)"
              :value="folder.id"
            />
          </el-select>
          <el-button text :loading="loading" @click="loadAll">刷新</el-button>
        </div>
      </div>

      <div v-if="loading && articles.length === 0" class="empty">正在加载资料…</div>
      <div v-else-if="articles.length === 0" class="empty">
        还没有资料。打开「插件」页生成授权码，在插件设置里选择书签文件夹导入；后台会自动抓取、切片和向量化。
      </div>

      <div v-else class="article-list">
        <article v-for="item in articles" :key="item.id" class="article-row">
          <div class="article-body">
            <div class="article-title-line">
              <h3 @click="openArticle(item)">{{ item.title }}</h3>
              <span :class="badgeClass(item.status)">{{ statusLabel(item.status) }}</span>
            </div>
            <p class="summary">{{ item.summary || '暂无摘要' }}</p>
            <div v-if="item.tags?.length" class="tag-line">
              <span v-for="tag in item.tags" :key="tag.id" class="tag-chip" :style="tagStyle(tag)">
                {{ tag.name }}
              </span>
            </div>
            <div v-if="item.folders?.length" class="folder-line">
              <span v-for="folder in item.folders" :key="folder.id" class="folder-chip">
                {{ folder.path }}
              </span>
            </div>
            <div class="meta">
              <span>{{ item.domain || '未知来源' }}</span>
              <span>{{ item.wordCount }} 字</span>
              <span>{{ item.chunkCount }} 片</span>
              <span>{{ item.language || '-' }}</span>
              <span>更新于 {{ formatTime(item.updatedAt) }}</span>
            </div>
          </div>
          <div class="article-actions">
            <span v-if="item.teamId && !teamFilter" class="shared-chip">已共享</span>
            <el-button text @click="openArticle(item)">查看</el-button>
            <el-button v-if="!teamFilter && !item.teamId" text @click="openShare(item)"
              >共享</el-button
            >
            <el-button v-if="!teamFilter && item.teamId" text @click="unshareArticle(item)"
              >取消共享</el-button
            >
            <el-button v-if="canDeleteArticle()" text type="danger" @click="deleteArticle(item)"
              >删除</el-button
            >
          </div>
        </article>
      </div>

      <div v-if="total > pageSize" class="pager">
        <el-pagination
          v-model:current-page="page"
          background
          layout="prev, pager, next"
          :page-size="pageSize"
          :total="total"
          @current-change="loadArticles"
        />
      </div>
    </section>

    <section class="panel imports-panel">
      <div class="panel-head">
        <div>
          <div class="eyebrow">BOOKMARK IMPORTS</div>
          <h2>最近导入</h2>
        </div>
        <el-button text :loading="loading" @click="loadImports">刷新</el-button>
      </div>
      <p v-if="imports.length === 0" class="empty compact">还没有导入任务。</p>
      <div v-else class="import-list">
        <div v-for="item in imports" :key="item.id" class="import-row">
          <div class="import-main">
            <b>#{{ item.id }}</b>
            <span class="path">{{ item.folderPath }}</span>
            <span :class="badgeClass(item.status)">{{ statusLabel(item.status) }}</span>
          </div>
          <div class="import-meta">
            <span>总数 {{ item.total }}</span>
            <span>成功 {{ item.success }}</span>
            <span>失败 {{ item.failed }}</span>
            <span>跳过 {{ item.skipped }}</span>
            <span>{{ formatTime(item.createdAt) }}</span>
          </div>
        </div>
      </div>
    </section>

    <el-drawer v-model="drawer" size="640px" :title="detail?.title || '资料详情'">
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
            @click="removeTag(tag)"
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
            @keyup.enter="addTag"
          />
          <el-button size="small" @click="addTag">添加</el-button>
        </div>
        <div v-if="detail.folders?.length" class="folder-line detail-tags">
          <span
            v-for="folder in detail.folders"
            :key="folder.id"
            class="folder-chip"
            :class="{ removable: detail.teamId }"
            @click="onFolderClick(folder)"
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
          <el-button size="small" @click="addTeamFolder">加入</el-button>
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
          <el-button v-if="canDeleteArticle()" type="danger" plain @click="deleteArticle(detail)">
            删除这篇资料
          </el-button>
        </div>
      </div>
    </el-drawer>

    <el-dialog v-model="shareDialog" title="共享到团队" width="440px">
      <div class="dialog-field">
        <span>选择团队</span>
        <el-select v-model="shareTeamId" placeholder="选择团队" style="width: 100%">
          <el-option
            v-for="team in teamStore.teams"
            :key="team.id"
            :label="team.name"
            :value="team.id"
          />
        </el-select>
      </div>
      <p class="dialog-hint">
        共享后团队成员可以在团队资料库和团队问答中检索这篇资料；你仍然保留个人副本。
      </p>
      <template #footer>
        <el-button @click="shareDialog = false">取消</el-button>
        <el-button type="primary" :loading="sharing" @click="submitShare">共享</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="tagDialog" title="标签管理" width="580px">
      <p class="tag-manager-hint">重命名、改色或删除标签；删除会同时移除资料上的标签关联。</p>
      <div v-if="tagDrafts.length === 0" class="empty compact">暂无标签。</div>
      <div v-else class="tag-manager-list">
        <div v-for="tag in tagDrafts" :key="tag.id" class="tag-manager-row">
          <el-color-picker v-model="tag.color" size="small" />
          <el-input v-model="tag.name" size="small" maxlength="64" />
          <span class="tag-count">{{ tag.count }} 篇</span>
          <el-button text :loading="isSavingTag(tag.id)" @click="saveTag(tag)">保存</el-button>
          <el-button text type="danger" :loading="isSavingTag(tag.id)" @click="deleteTag(tag)"
            >删除</el-button
          >
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<style scoped src="./library-view.css"></style>
