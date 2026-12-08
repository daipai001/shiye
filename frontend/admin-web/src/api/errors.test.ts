import { describe, expect, it } from 'vitest'
import { apiErrorMessage } from './errors'

describe('apiErrorMessage', () => {
  it('prefers the backend message', () => {
    const error = {
      isAxiosError: true,
      response: { data: { code: 40001, message: '参数错误' } }
    }

    expect(apiErrorMessage(error, 'fallback')).toBe('参数错误')
  })

  it('maps timeouts', () => {
    const error = { isAxiosError: true, code: 'ECONNABORTED' }

    expect(apiErrorMessage(error, 'fallback')).toBe('请求超时，请稍后重试')
  })

  it('maps network failures', () => {
    const error = { isAxiosError: true }

    expect(apiErrorMessage(error, 'fallback')).toBe('无法连接后端服务，请确认管理端 API 已启动')
  })

  it('falls back for unknown errors', () => {
    expect(apiErrorMessage(new Error('boom'), 'fallback')).toBe('fallback')
  })
})
