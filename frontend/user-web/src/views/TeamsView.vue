<script setup lang="ts">
import { onMounted } from 'vue'
import { useTeamsView } from '../composables/useTeamsView'
import { formatUtcTime } from '../utils/time'

const {
  auth,
  teamStore,
  selectedId,
  detail,
  detailLoading,
  teamTags,
  teamFolders,
  tagDialog,
  tagName,
  tagColor,
  folderDialog,
  folderName,
  createDialog,
  createName,
  creating,
  editDialog,
  editForm,
  savingEdit,
  memberDialog,
  memberEmail,
  memberRole,
  addingMember,
  joinDialog,
  joinCode,
  joining,
  inviteDialog,
  inviteRole,
  inviteEmail,
  inviteLoading,
  invite,
  inviteCopied,
  canManage,
  isOwner,
  roleLabel,
  roleClass,
  loadTeams,
  selectTeam,
  onTagChipClick,
  onFolderChipClick,
  openTagDialog,
  createTeamTag,
  openFolderDialog,
  createTeamFolder,
  submitCreate,
  openEdit,
  submitEdit,
  openMemberDialog,
  submitMember,
  openJoin,
  submitJoin,
  openInvite,
  createInvite,
  copyInvite,
  changeRole,
  removeMember,
  transferOwner,
  dissolveTeam,
  leaveTeam
} = useTeamsView()

onMounted(() => loadTeams())
</script>

<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h1>团队</h1>
        <p>把资料共享给团队成员，一起检索和问答。团队配额独立于个人配额。</p>
      </div>
      <div class="page-actions">
        <el-button text :loading="teamStore.loading" @click="loadTeams()">刷新</el-button>
        <el-button @click="openJoin">加入团队</el-button>
        <el-button type="primary" @click="createDialog = true">新建团队</el-button>
      </div>
    </div>

    <div v-if="teamStore.teams.length === 0 && !teamStore.loading" class="empty">
      还没有团队。新建一个团队，把需要共享的资料放进去。
    </div>

    <div v-else class="team-layout">
      <aside class="team-list">
        <button
          v-for="team in teamStore.teams"
          :key="team.id"
          type="button"
          class="team-card"
          :class="{ active: team.id === selectedId }"
          @click="selectTeam(team)"
        >
          <span class="team-card-head">
            <b>{{ team.name }}</b>
            <i :class="roleClass(team.myRole)">{{ roleLabel(team.myRole) }}</i>
          </span>
          <span class="team-card-meta"
            >{{ team.memberCount }} 人 ·
            {{ team.monthlyTokenQuota.toLocaleString() }} tokens/月</span
          >
        </button>
      </aside>

      <section v-if="detail" class="panel team-detail">
        <div class="detail-head">
          <div>
            <div class="eyebrow">TEAM</div>
            <h2>{{ detail.name }}</h2>
            <p>ID {{ detail.id }} · 创建于 {{ formatUtcTime(detail.createdAt) }}</p>
          </div>
          <div class="detail-actions">
            <el-button v-if="isOwner" text @click="openEdit">编辑团队</el-button>
            <el-button v-if="isOwner" text type="danger" @click="dissolveTeam">解散团队</el-button>
            <el-button v-if="detail.myRole !== 'OWNER'" text type="danger" @click="leaveTeam"
              >退出团队</el-button
            >
          </div>
        </div>

        <div class="quota-grid">
          <div class="quota-card">
            <span>成员</span>
            <b>{{ detail.memberCount }}</b>
          </div>
          <div class="quota-card">
            <span>月 token 配额</span>
            <b>{{ detail.monthlyTokenQuota.toLocaleString() }}</b>
          </div>
          <div class="quota-card">
            <span>月成本配额</span>
            <b>¥{{ Number(detail.monthlyCostQuota).toFixed(2) }}</b>
          </div>
        </div>

        <div class="member-head">
          <div>
            <div class="eyebrow">MEMBERS</div>
            <h3>成员</h3>
          </div>
          <div v-if="canManage" class="member-actions-head">
            <el-button size="small" @click="openInvite">邀请码</el-button>
            <el-button size="small" type="primary" @click="openMemberDialog"> 添加成员 </el-button>
          </div>
        </div>

        <div class="member-list">
          <div v-for="member in detail.members" :key="member.userId" class="member-row">
            <div class="member-main">
              <b>
                {{ member.displayName || member.email }}
                <em v-if="member.userId === auth.user?.id">你</em>
              </b>
              <span>{{ member.email }}</span>
            </div>
            <span :class="roleClass(member.role)">{{ roleLabel(member.role) }}</span>
            <span class="member-joined">{{ formatUtcTime(member.joinedAt) }}</span>
            <div class="member-actions">
              <template
                v-if="canManage && member.role !== 'OWNER' && member.userId !== auth.user?.id"
              >
                <el-select
                  v-if="isOwner"
                  :model-value="member.role"
                  size="small"
                  class="role-select"
                  @change="(value: 'ADMIN' | 'MEMBER') => changeRole(member, value)"
                >
                  <el-option label="管理员" value="ADMIN" />
                  <el-option label="成员" value="MEMBER" />
                </el-select>
                <el-button v-if="isOwner" text @click="transferOwner(member)">转让</el-button>
                <el-button text type="danger" @click="removeMember(member)">移除</el-button>
              </template>
            </div>
          </div>
        </div>

        <div class="taxonomy-head">
          <div>
            <div class="eyebrow">TAXONOMY</div>
            <h3>标签与文件夹</h3>
          </div>
          <div class="member-actions-head">
            <el-button size="small" @click="openTagDialog">添加标签</el-button>
            <el-button size="small" @click="openFolderDialog">添加文件夹</el-button>
          </div>
        </div>
        <div class="taxonomy-group">
          <span class="taxonomy-label">标签</span>
          <div class="taxonomy-chips">
            <span
              v-for="tag in teamTags"
              :key="tag.id"
              class="team-tag-chip"
              :class="{ removable: canManage }"
              :style="{ borderColor: tag.color || '#d7d4cc' }"
              @click="onTagChipClick(tag)"
            >
              {{ tag.name }} <b>{{ tag.articleCount || 0 }}</b> <em v-if="canManage">×</em>
            </span>
            <span v-if="teamTags.length === 0" class="muted">暂无团队标签</span>
          </div>
        </div>
        <div class="taxonomy-group">
          <span class="taxonomy-label">文件夹</span>
          <div class="taxonomy-chips">
            <span
              v-for="folder in teamFolders"
              :key="folder.id"
              class="team-folder-chip"
              :class="{ removable: canManage }"
              @click="onFolderChipClick(folder)"
            >
              {{ folder.path }} <b>{{ folder.articleCount || 0 }}</b> <em v-if="canManage">×</em>
            </span>
            <span v-if="teamFolders.length === 0" class="muted">暂无团队文件夹</span>
          </div>
        </div>
      </section>

      <section v-else class="panel team-detail empty-detail">
        <p>{{ detailLoading ? '正在加载团队…' : '选择左侧团队查看成员。' }}</p>
      </section>
    </div>

    <el-dialog v-model="joinDialog" title="加入团队" width="440px">
      <div class="dialog-field">
        <span>邀请码</span>
        <el-input
          v-model="joinCode"
          maxlength="32"
          placeholder="输入团队邀请码"
          @keyup.enter="submitJoin"
        />
      </div>
      <p class="dialog-hint">邀请码由团队所有者或管理员生成，单次使用，7 天内有效。</p>
      <template #footer>
        <el-button @click="joinDialog = false">取消</el-button>
        <el-button type="primary" :loading="joining" @click="submitJoin">加入</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="inviteDialog" title="生成邀请码" width="480px">
      <template v-if="!invite">
        <div class="dialog-field">
          <span>加入后的角色</span>
          <el-select v-model="inviteRole" style="width: 100%">
            <el-option label="成员" value="MEMBER" />
            <el-option v-if="isOwner" label="管理员" value="ADMIN" />
          </el-select>
        </div>
        <div class="dialog-field">
          <span>邮箱（可选，配置 SMTP 后发送邀请邮件）</span>
          <el-input
            v-model="inviteEmail"
            type="email"
            maxlength="190"
            placeholder="member@example.com"
          />
        </div>
        <p class="dialog-hint">邀请码单次使用，7 天内有效；成员使用后自动加入团队。</p>
      </template>
      <template v-else>
        <p class="dialog-hint">把下面的邀请码发给对方；使用后立即失效。</p>
        <div class="invite-code-row">
          <code>{{ invite.code }}</code>
          <el-button text type="primary" @click="copyInvite">
            {{ inviteCopied ? '已复制' : '复制' }}
          </el-button>
        </div>
        <p class="dialog-hint">
          角色：{{ roleLabel(invite.role) }} · 过期时间：{{ formatUtcTime(invite.expiresAt) }}
        </p>
      </template>
      <template #footer>
        <el-button @click="inviteDialog = false">关闭</el-button>
        <el-button v-if="!invite" type="primary" :loading="inviteLoading" @click="createInvite">
          生成
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="tagDialog" title="添加团队标签" width="440px">
      <div class="dialog-field">
        <span>标签名</span>
        <el-input
          v-model="tagName"
          maxlength="64"
          placeholder="例如：竞品调研"
          @keyup.enter="createTeamTag"
        />
      </div>
      <div class="dialog-field">
        <span>颜色</span>
        <el-color-picker v-model="tagColor" />
      </div>
      <p class="dialog-hint">团队成员都可以给共享资料添加标签。</p>
      <template #footer>
        <el-button @click="tagDialog = false">取消</el-button>
        <el-button type="primary" @click="createTeamTag">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="folderDialog" title="添加团队文件夹" width="440px">
      <div class="dialog-field">
        <span>文件夹名</span>
        <el-input
          v-model="folderName"
          maxlength="64"
          placeholder="例如：用户研究"
          @keyup.enter="createTeamFolder"
        />
      </div>
      <p class="dialog-hint">团队文件夹只用于组织共享资料，不会改变本地浏览器书签。</p>
      <template #footer>
        <el-button @click="folderDialog = false">取消</el-button>
        <el-button type="primary" @click="createTeamFolder">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="createDialog" title="新建团队" width="440px">
      <div class="dialog-field">
        <span>团队名称</span>
        <el-input v-model="createName" maxlength="64" placeholder="例如：内容研究组" />
      </div>
      <p class="dialog-hint">创建后你将成为团队所有者，可邀请成员并设置团队配额。</p>
      <template #footer>
        <el-button @click="createDialog = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="editDialog" title="编辑团队" width="460px">
      <div class="dialog-field">
        <span>团队名称</span>
        <el-input v-model="editForm.name" maxlength="64" />
      </div>
      <div class="dialog-field">
        <span>月 token 配额</span>
        <el-input-number
          v-model="editForm.monthlyTokenQuota"
          :min="0"
          :step="100000"
          style="width: 100%"
        />
      </div>
      <div class="dialog-field">
        <span>月成本配额（¥）</span>
        <el-input-number
          v-model="editForm.monthlyCostQuota"
          :min="0"
          :step="1"
          :precision="2"
          style="width: 100%"
        />
      </div>
      <p class="dialog-hint">团队问答会同时受个人配额和团队配额限制。</p>
      <template #footer>
        <el-button @click="editDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingEdit" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="memberDialog" title="添加成员" width="440px">
      <div class="dialog-field">
        <span>成员邮箱</span>
        <el-input v-model="memberEmail" maxlength="190" placeholder="member@example.com" />
      </div>
      <div class="dialog-field">
        <span>角色</span>
        <el-select v-model="memberRole" style="width: 100%">
          <el-option label="成员" value="MEMBER" />
          <el-option v-if="isOwner" label="管理员" value="ADMIN" />
        </el-select>
      </div>
      <p class="dialog-hint">
        对方必须先注册拾页；管理员可以添加/移除成员，所有者可以管理管理员和团队配额。
      </p>
      <template #footer>
        <el-button @click="memberDialog = false">取消</el-button>
        <el-button type="primary" :loading="addingMember" @click="submitMember">添加</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped src="./teams-view.css"></style>
