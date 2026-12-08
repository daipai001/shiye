import { describe, expect, it, vi } from 'vitest';
import { proxyFetchWith, type ProxyApiResponse } from './proxy-transport';

function sender(result?: ProxyApiResponse) {
  return vi.fn(async () => result);
}

describe('proxyFetchWith', () => {
  it('sends method, headers and body to the background', async () => {
    const send = sender({ ok: true, status: 200, text: '{"code":0,"data":null}' });

    const response = await proxyFetchWith(send, '/bookmark-imports', {
      method: 'POST',
      headers: { Authorization: 'Bearer token' },
      body: '{"items":[]}',
    });

    expect(send).toHaveBeenCalledWith({
      type: 'SHIYE_API_REQUEST',
      path: '/bookmark-imports',
      method: 'POST',
      headers: { authorization: 'Bearer token' },
      body: '{"items":[]}',
    });
    expect(response.status).toBe(200);
  });

  it('maps background errors to ApiError', async () => {
    const send = sender({
      ok: false,
      status: 401,
      message: '登录已失效',
      code: 40101,
    });

    await expect(proxyFetchWith(send, '/users/me', {})).rejects.toMatchObject({
      name: 'ApiError',
      status: 401,
      code: 40101,
      message: '登录已失效',
    });
  });

  it('reports a missing background response', async () => {
    const send = sender(undefined);

    await expect(proxyFetchWith(send, '/health', {})).rejects.toMatchObject({
      name: 'ApiError',
      status: 0,
    });
  });

  it('supports empty 204 responses', async () => {
    const send = sender({ ok: true, status: 204, text: '' });

    const response = await proxyFetchWith(send, '/health', {});

    expect(response.status).toBe(204);
    await expect(response.text()).resolves.toBe('');
  });
});
