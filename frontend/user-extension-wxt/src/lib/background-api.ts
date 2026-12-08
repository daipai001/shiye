import { ApiError } from './api-error';
import { parseApiResponse } from './api-response';
import { clearAuth, getSettings, updateTokens } from './storage';
import type {
  ApiResult,
  ChatDone,
  ChatMeta,
  ChatRequest,
  ChatUsage,
  Citation,
  PageChatRequest,
  StreamHandlers,
  TokenResponse,
} from './types';

let refreshPromise: Promise<boolean> | null = null;

async function refreshAccessToken(): Promise<boolean> {
  if (refreshPromise) return refreshPromise;
  refreshPromise = (async () => {
    const settings = await getSettings();
    if (!settings.shiyeRefreshToken) return false;
    try {
      const response = await fetch(`${settings.apiBaseUrl}/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Client': 'extension' },
        body: JSON.stringify({ refreshToken: settings.shiyeRefreshToken }),
      });
      const payload = (await response.json().catch(() => null)) as ApiResult<TokenResponse> | null;
      if (!response.ok || !payload || payload.code !== 0) return false;
      await updateTokens(payload.data);
      return true;
    } catch {
      return false;
    }
  })().finally(() => {
    refreshPromise = null;
  });
  return refreshPromise;
}

async function authHeaders(extra?: HeadersInit): Promise<Headers> {
  const settings = await getSettings();
  const headers = new Headers(extra);
  headers.set('Content-Type', 'application/json');
  headers.set('X-Client', 'extension');
  if (settings.shiyeAccessToken) {
    headers.set('Authorization', `Bearer ${settings.shiyeAccessToken}`);
  }
  return headers;
}

/** Background-only fetch with auth and one token refresh retry. */
export async function authorizedFetch(
  path: string,
  options: RequestInit = {},
  allowRefresh = true,
): Promise<Response> {
  const settings = await getSettings();
  const headers = await authHeaders(options.headers);
  const response = await fetch(`${settings.apiBaseUrl}${path}`, { ...options, headers });
  if (response.status === 401 && allowRefresh && !path.startsWith('/auth/')) {
    if (await refreshAccessToken()) {
      return authorizedFetch(path, options, false);
    }
    await clearAuth();
    throw new ApiError('登录已失效，请重新在拾页网页端生成授权码', 401, 40101);
  }
  return response;
}

/** Background-only request; host permissions make it independent of page CORS. */
export async function requestDirect<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await authorizedFetch(path, options);
  return parseApiResponse<T>(response);
}

function parseSseBlock(block: string): { event: string; data: unknown } | null {
  let event = 'message';
  const dataLines: string[] = [];
  for (const rawLine of block.split('\n')) {
    const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
    if (line.startsWith('event:')) event = line.slice(6).trim();
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart());
  }
  if (!dataLines.length) return null;
  try {
    return { event, data: JSON.parse(dataLines.join('\n')) };
  } catch {
    return null;
  }
}

/** Background-only SSE implementation; all UI/content code uses streamChat(). */
export async function streamChatDirect(
  path: '/chat/stream' | '/chat/page-stream',
  payload: ChatRequest | PageChatRequest,
  handlers: StreamHandlers,
  signal: AbortSignal,
): Promise<void> {
  const run = async (): Promise<Response> => {
    const settings = await getSettings();
    const headers = await authHeaders({ Accept: 'text/event-stream' });
    const response = await fetch(`${settings.apiBaseUrl}${path}`, {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
      signal,
    });
    if (response.status === 401 && (await refreshAccessToken())) {
      const retrySettings = await getSettings();
      const retryHeaders = await authHeaders({ Accept: 'text/event-stream' });
      return fetch(`${retrySettings.apiBaseUrl}${path}`, {
        method: 'POST',
        headers: retryHeaders,
        body: JSON.stringify(payload),
        signal,
      });
    }
    return response;
  };

  const response = await run();
  if (!response.ok || !response.body) {
    if (response.status === 401) {
      await clearAuth();
    }
    const errorPayload = (await response.json().catch(() => null)) as {
      message?: string;
      code?: number;
    } | null;
    throw new ApiError(
      errorPayload?.message || `请求失败（${response.status}）`,
      response.status,
      errorPayload?.code,
    );
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';
  const citations: Citation[] = [];

  const dispatch = (block: string) => {
    const parsed = parseSseBlock(block);
    if (!parsed) return;
    const { event, data } = parsed;
    if (event === 'meta') {
      handlers.onMeta?.(data as ChatMeta);
    } else if (event === 'delta') {
      handlers.onDelta?.((data as { text?: string }).text || '');
    } else if (event === 'citation') {
      citations.push(data as Citation);
      handlers.onCitations?.([...citations]);
    } else if (event === 'usage') {
      handlers.onUsage?.(data as ChatUsage);
    } else if (event === 'done') {
      handlers.onDone?.(data as ChatDone);
    } else if (event === 'error') {
      const error = data as { message?: string; code?: string };
      handlers.onError?.(error.message || '回答失败', error.code);
    }
  };

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
      let boundary = buffer.indexOf('\n\n');
      while (boundary >= 0) {
        dispatch(buffer.slice(0, boundary));
        buffer = buffer.slice(boundary + 2);
        boundary = buffer.indexOf('\n\n');
      }
    }
    if (buffer.trim()) dispatch(buffer);
  } finally {
    reader.releaseLock();
  }
}
