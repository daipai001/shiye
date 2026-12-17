<script setup lang="ts">
import type { TeamMember } from '../api/types'
import { roleClass, roleLabel } from '../utils/teamDisplay'
import { formatUtcTime } from '../utils/time'

defineProps<{
  members: TeamMember[]
  currentUserId?: string
  canManage: boolean
  isOwner: boolean
}>()

const emit = defineEmits<{
  'open-invite': []
  'open-add-member': []
  'change-role': [member: TeamMember, role: 'ADMIN' | 'MEMBER']
  'transfer-owner': [member: TeamMember]
  'remove-member': [member: TeamMember]
}>()
</script>

<template>
  <div class="member-head">
    <div>
      <div class="eyebrow">MEMBERS</div>
      <h3>成员</h3>
    </div>
    <div v-if="canManage" class="member-actions-head">
      <el-button size="small" @click="emit('open-invite')">邀请码</el-button>
      <el-button size="small" type="primary" @click="emit('open-add-member')"> 添加成员 </el-button>
    </div>
  </div>

  <div class="member-list">
    <div v-for="member in members" :key="member.userId" class="member-row">
      <div class="member-main">
        <b>
          {{ member.displayName || member.email }}
          <em v-if="member.userId === currentUserId">你</em>
        </b>
        <span>{{ member.email }}</span>
      </div>
      <span :class="roleClass(member.role)">{{ roleLabel(member.role) }}</span>
      <span class="member-joined">{{ formatUtcTime(member.joinedAt) }}</span>
      <div class="member-actions">
        <template v-if="canManage && member.role !== 'OWNER' && member.userId !== currentUserId">
          <el-select
            v-if="isOwner"
            :model-value="member.role"
            size="small"
            class="role-select"
            @change="(value: 'ADMIN' | 'MEMBER') => emit('change-role', member, value)"
          >
            <el-option label="管理员" value="ADMIN" />
            <el-option label="成员" value="MEMBER" />
          </el-select>
          <el-button v-if="isOwner" text @click="emit('transfer-owner', member)">转让</el-button>
          <el-button text type="danger" @click="emit('remove-member', member)">移除</el-button>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped src="../styles/team-shared.css"></style>
<style scoped src="./team-members-section.css"></style>
