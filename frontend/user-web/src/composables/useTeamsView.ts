import { computed, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api from '../api/client'
import { useAuthStore } from '../stores/auth'
import { useTeamStore } from '../stores/teams'
import type {
  ApiResult,
  ArticleFolder,
  Tag,
  Team,
  TeamDetail,
  TeamInvite,
  TeamMember
} from '../api/types'

export function useTeamsView() {
  const auth = useAuthStore()
  const teamStore = useTeamStore()

  const selectedId = ref('')
  const detail = ref<TeamDetail | null>(null)
  const detailLoading = ref(false)
  const teamTags = ref<Tag[]>([])
  const teamFolders = ref<ArticleFolder[]>([])

  const tagDialog = ref(false)
  const tagName = ref('')
  const tagColor = ref('#3b82f6')
  const folderDialog = ref(false)
  const folderName = ref('')

  const createDialog = ref(false)
  const createName = ref('')
  const creating = ref(false)

  const editDialog = ref(false)
  const editForm = reactive({
    name: '',
    monthlyTokenQuota: 0,
    monthlyCostQuota: 0
  })
  const savingEdit = ref(false)

  const memberDialog = ref(false)
  const memberEmail = ref('')
  const memberRole = ref<'ADMIN' | 'MEMBER'>('MEMBER')
  const addingMember = ref(false)

  const joinDialog = ref(false)
  const joinCode = ref('')
  const joining = ref(false)

  const inviteDialog = ref(false)
  const inviteRole = ref<'ADMIN' | 'MEMBER'>('MEMBER')
  const inviteEmail = ref('')
  const inviteLoading = ref(false)
  const invite = ref<TeamInvite | null>(null)
  const inviteCopied = ref(false)

  const selected = computed(
    () => teamStore.teams.find((team) => team.id === selectedId.value) || null
  )
  const canManage = computed(
    () => selected.value?.myRole === 'OWNER' || selected.value?.myRole === 'ADMIN'
  )
  const isOwner = computed(() => selected.value?.myRole === 'OWNER')

  function roleLabel(role: string) {
    if (role === 'OWNER') return '所有者'
    if (role === 'ADMIN') return '管理员'
    return '成员'
  }

  function roleClass(role: string) {
    return `role-${role.toLowerCase()}`
  }

  async function loadTeams(preferId?: string) {
    await teamStore.load()
    const target = preferId
      ? teamStore.teams.find((team) => team.id === preferId)
      : teamStore.teams.find((team) => team.id === selectedId.value) || teamStore.teams[0]
    if (target) {
      selectedId.value = target.id
      await loadDetail(target.id)
    } else {
      selectedId.value = ''
      detail.value = null
    }
  }

  async function loadDetail(teamId: string) {
    detailLoading.value = true
    try {
      const { data } = await api.get<ApiResult<TeamDetail>>(`/teams/${teamId}`)
      detail.value = data.data
      await loadTaxonomy(teamId)
    } catch {
      detail.value = null
      ElMessage.error('读取团队详情失败')
    } finally {
      detailLoading.value = false
    }
  }

  async function loadTaxonomy(teamId: string) {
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

  async function selectTeam(team: Team) {
    selectedId.value = team.id
    await loadDetail(team.id)
  }

  function onTagChipClick(tag: Tag) {
    if (canManage.value) {
      void deleteTeamTag(tag)
    }
  }

  function onFolderChipClick(folder: ArticleFolder) {
    if (canManage.value) {
      void deleteTeamFolder(folder)
    }
  }

  function openTagDialog() {
    tagName.value = ''
    tagColor.value = '#3b82f6'
    tagDialog.value = true
  }

  async function createTeamTag() {
    if (!selected.value) return
    if (!tagName.value.trim()) {
      ElMessage.warning('请填写标签名')
      return
    }
    try {
      await api.post(`/teams/${selected.value.id}/tags`, {
        name: tagName.value.trim(),
        color: tagColor.value
      })
      ElMessage.success('团队标签已创建')
      tagDialog.value = false
      await loadTaxonomy(selected.value.id)
    } catch {
      ElMessage.error('创建团队标签失败')
    }
  }

  async function deleteTeamTag(tag: Tag) {
    if (!selected.value) return
    try {
      await ElMessageBox.confirm(
        `删除团队标签「${tag.name}」？所有资料上的该标签关联会被移除。`,
        '删除团队标签',
        { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.delete(`/teams/${selected.value.id}/tags/${tag.id}`)
      ElMessage.success('团队标签已删除')
      await loadTaxonomy(selected.value.id)
    } catch {
      ElMessage.error('删除团队标签失败')
    }
  }

  function openFolderDialog() {
    folderName.value = ''
    folderDialog.value = true
  }

  async function createTeamFolder() {
    if (!selected.value) return
    if (!folderName.value.trim()) {
      ElMessage.warning('请填写文件夹名')
      return
    }
    try {
      await api.post(`/teams/${selected.value.id}/folders`, {
        name: folderName.value.trim()
      })
      ElMessage.success('团队文件夹已创建')
      folderDialog.value = false
      await loadTaxonomy(selected.value.id)
    } catch {
      ElMessage.error('创建团队文件夹失败')
    }
  }

  async function deleteTeamFolder(folder: ArticleFolder) {
    if (!selected.value) return
    try {
      await ElMessageBox.confirm(
        `删除团队文件夹「${folder.path}」？资料本身不会被删除。`,
        '删除团队文件夹',
        { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.delete(`/teams/${selected.value.id}/folders/${folder.id}`)
      ElMessage.success('团队文件夹已删除')
      await loadTaxonomy(selected.value.id)
    } catch {
      ElMessage.error('删除团队文件夹失败')
    }
  }

  async function submitCreate() {
    if (!createName.value.trim()) {
      ElMessage.warning('请填写团队名称')
      return
    }
    creating.value = true
    try {
      const { data } = await api.post<ApiResult<TeamDetail>>('/teams', {
        name: createName.value.trim()
      })
      ElMessage.success('团队已创建')
      createDialog.value = false
      createName.value = ''
      await loadTeams(data.data.id)
    } catch {
      ElMessage.error('创建团队失败')
    } finally {
      creating.value = false
    }
  }

  function openEdit() {
    if (!selected.value) return
    editForm.name = selected.value.name
    editForm.monthlyTokenQuota = selected.value.monthlyTokenQuota
    editForm.monthlyCostQuota = Number(selected.value.monthlyCostQuota)
    editDialog.value = true
  }

  async function submitEdit() {
    if (!selected.value) return
    if (!editForm.name.trim()) {
      ElMessage.warning('请填写团队名称')
      return
    }
    savingEdit.value = true
    try {
      await api.put(`/teams/${selected.value.id}`, {
        name: editForm.name.trim(),
        monthlyTokenQuota: editForm.monthlyTokenQuota,
        monthlyCostQuota: editForm.monthlyCostQuota
      })
      ElMessage.success('团队信息已更新')
      editDialog.value = false
      await loadTeams(selected.value.id)
    } catch {
      ElMessage.error('更新团队失败')
    } finally {
      savingEdit.value = false
    }
  }

  function openMemberDialog() {
    memberEmail.value = ''
    memberRole.value = 'MEMBER'
    memberDialog.value = true
  }

  async function submitMember() {
    if (!selected.value) return
    if (!memberEmail.value.trim()) {
      ElMessage.warning('请填写成员邮箱')
      return
    }
    addingMember.value = true
    try {
      await api.post(`/teams/${selected.value.id}/members`, {
        email: memberEmail.value.trim(),
        role: memberRole.value
      })
      ElMessage.success('成员已添加')
      memberDialog.value = false
      await loadTeams(selected.value.id)
    } catch {
      ElMessage.error('添加成员失败，请确认邮箱已注册且不在团队中')
    } finally {
      addingMember.value = false
    }
  }

  function openJoin() {
    joinCode.value = ''
    joinDialog.value = true
  }

  async function submitJoin() {
    if (!joinCode.value.trim()) {
      ElMessage.warning('请输入邀请码')
      return
    }
    joining.value = true
    try {
      const { data } = await api.post<ApiResult<TeamDetail>>('/teams/join', {
        code: joinCode.value.trim()
      })
      ElMessage.success(`已加入「${data.data.name}」`)
      joinDialog.value = false
      await loadTeams(data.data.id)
    } catch {
      ElMessage.error('加入失败，邀请码可能无效、过期或已被使用')
    } finally {
      joining.value = false
    }
  }

  function openInvite() {
    invite.value = null
    inviteRole.value = 'MEMBER'
    inviteEmail.value = ''
    inviteCopied.value = false
    inviteDialog.value = true
  }

  async function createInvite() {
    if (!selected.value) return
    inviteLoading.value = true
    try {
      const { data } = await api.post<ApiResult<TeamInvite>>(
        `/teams/${selected.value.id}/invites`,
        {
          role: inviteRole.value,
          email: inviteEmail.value.trim() || undefined
        }
      )
      invite.value = data.data
      inviteCopied.value = false
    } catch {
      ElMessage.error('生成邀请码失败')
    } finally {
      inviteLoading.value = false
    }
  }

  async function copyInvite() {
    if (!invite.value) return
    try {
      await navigator.clipboard.writeText(invite.value.code)
      inviteCopied.value = true
      ElMessage.success('邀请码已复制')
    } catch {
      ElMessage.info('请手动复制邀请码')
    }
  }

  async function changeRole(member: TeamMember, role: 'ADMIN' | 'MEMBER') {
    if (!selected.value) return
    try {
      await api.put(`/teams/${selected.value.id}/members/${member.userId}`, { role })
      ElMessage.success('角色已更新')
      await loadTeams(selected.value.id)
    } catch {
      ElMessage.error('更新角色失败')
    }
  }

  async function removeMember(member: TeamMember) {
    if (!selected.value) return
    try {
      await ElMessageBox.confirm(
        `将 ${member.email} 移出团队？移出后该成员将不能继续访问团队资料。`,
        '移除成员',
        { confirmButtonText: '移除', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.delete(`/teams/${selected.value.id}/members/${member.userId}`)
      ElMessage.success('成员已移除')
      await loadTeams(selected.value.id)
    } catch {
      ElMessage.error('移除成员失败')
    }
  }

  async function transferOwner(member: TeamMember) {
    if (!selected.value) return
    try {
      await ElMessageBox.confirm(
        `将团队所有权转让给 ${member.email}？转让后你将成为管理员，只有新所有者可以解散团队。`,
        '转让所有权',
        { confirmButtonText: '转让', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.post(`/teams/${selected.value.id}/transfer`, { userId: member.userId })
      ElMessage.success('所有权已转让')
      await loadTeams(selected.value.id)
    } catch {
      ElMessage.error('转让所有权失败')
    }
  }

  async function dissolveTeam() {
    if (!selected.value) return
    try {
      await ElMessageBox.confirm(
        `解散「${selected.value.name}」？团队成员会被移除，共享资料会回到各自所有者的个人资料库，邀请码全部失效。`,
        '解散团队',
        { confirmButtonText: '解散团队', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.delete(`/teams/${selected.value.id}`)
      ElMessage.success('团队已解散')
      selectedId.value = ''
      await loadTeams()
    } catch {
      ElMessage.error('解散团队失败')
    }
  }

  async function leaveTeam() {
    if (!selected.value) return
    try {
      await ElMessageBox.confirm(
        `退出「${selected.value.name}」？退出后需要重新被邀请才能访问团队资料。`,
        '退出团队',
        { confirmButtonText: '退出', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
    try {
      await api.post(`/teams/${selected.value.id}/leave`)
      ElMessage.success('已退出团队')
      selectedId.value = ''
      await loadTeams()
    } catch {
      ElMessage.error('退出团队失败')
    }
  }

  return {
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
  }
}
