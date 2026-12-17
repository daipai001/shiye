import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import api from '../api/client'
import { apiErrorMessage } from '../api/errors'
import type { ApiResult, TokenResponse } from '../api/types'
import { useAuthStore } from '../stores/auth'

type Mode = 'login' | 'register'

export function useLoginView() {
  const router = useRouter()
  const auth = useAuthStore()

  const mode = ref<Mode>('login')
  const email = ref('')
  const password = ref('')
  const confirmPassword = ref('')
  const displayName = ref('')
  const invitationCode = ref('')
  const loading = ref(false)
  const forgotOpen = ref(false)
  const forgotEmail = ref('')
  const sendingReset = ref(false)

  function switchMode(next: Mode) {
    mode.value = next
    confirmPassword.value = ''
  }

  function validate(): string | null {
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.value.trim())) {
      return '请输入有效的邮箱地址'
    }
    if (password.value.length < 8) {
      return '密码至少 8 位'
    }
    if (password.value.length > 72) {
      return '密码最多 72 位'
    }
    if (
      mode.value === 'register' &&
      (!/[A-Za-z]/.test(password.value) || !/\d/.test(password.value))
    ) {
      return '密码需同时包含字母和数字'
    }
    if (mode.value === 'register') {
      if (confirmPassword.value !== password.value) {
        return '两次输入的密码不一致'
      }
      if (displayName.value.trim().length > 64) {
        return '昵称最多 64 个字符'
      }
    }
    return null
  }

  function openForgot() {
    forgotEmail.value = email.value.trim()
    forgotOpen.value = true
  }

  async function sendPasswordReset() {
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(forgotEmail.value.trim())) {
      ElMessage.warning('请输入有效的邮箱地址')
      return
    }
    sendingReset.value = true
    try {
      await api.post('/auth/password/forgot', { email: forgotEmail.value.trim() })
      ElMessage.success('如果该邮箱已注册，重置邮件会很快送达')
      forgotOpen.value = false
    } catch (error) {
      ElMessage.error(apiErrorMessage(error, '发送重置邮件失败'))
    } finally {
      sendingReset.value = false
    }
  }

  async function submit() {
    const invalid = validate()
    if (invalid) {
      ElMessage.warning(invalid)
      return
    }

    loading.value = true
    try {
      const endpoint = mode.value === 'login' ? '/auth/login' : '/auth/register'
      const payload =
        mode.value === 'login'
          ? { email: email.value.trim(), password: password.value }
          : {
              email: email.value.trim(),
              password: password.value,
              displayName: displayName.value.trim() || undefined,
              invitationCode: invitationCode.value.trim() || undefined
            }
      const { data } = await api.post<ApiResult<TokenResponse>>(endpoint, payload)
      auth.setSession(data.data)
      ElMessage.success(mode.value === 'login' ? '登录成功' : '注册成功，已为你创建知识库')
      router.push('/library')
    } catch (error) {
      ElMessage.error(apiErrorMessage(error, mode.value === 'login' ? '登录失败' : '注册失败'))
    } finally {
      loading.value = false
    }
  }

  return {
    mode,
    email,
    password,
    confirmPassword,
    displayName,
    invitationCode,
    loading,
    forgotOpen,
    forgotEmail,
    sendingReset,
    switchMode,
    openForgot,
    sendPasswordReset,
    submit
  }
}
