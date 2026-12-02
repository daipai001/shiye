import { browser } from 'wxt/browser';
import { clearAuth, getSettings, setAuth, updateTokens, webBase } from './storage';
import type {
  ApiResult,
  BookmarkFolder,
  ChatDone,
  ChatMessage,
  ChatMeta,
  ChatRequest,
  ChatScope,
  ChatUsage,
  Citation,
  Conversation,
  ImportItem,
  ImportTask,
  PageChatRequest,
  PageResult,
  PluginSettings,
  Quota,
  StreamHandlers,
  TagOption,
  TeamOption,
  TeamTaxonomyOptions,
  TokenResponse,
  UserSummary,
} from './types';

export class ApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
    public readonly code?: number,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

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

function isExtensionPage(): boolean {
  return /^(chrome|moz|safari-web)-extension:$/.test(location.protocol);
}

function headerRecord(headers?: HeadersInit): Record<string, string> {
  const record: Record<string, string> = {};
  new Headers(headers).forEach((value, key) => {
    record[key] = value;
  });
  return record;
}

interface ProxyApiResponse {
  ok: boolean;
  status: number;
  text?: string;
  message?: string;
  code?: number;
}

async function proxyFetch(path: string, options: RequestInit): Promise<Response> {
  const result = (await browser.runtime.sendMessage({
    type: 'SHIYE_API_REQUEST',
    path,
    method: options.method || 'GET',
    headers: headerRecord(options.headers),
    body: typeof options.body === 'string' ? options.body : null,
  })) as ProxyApiResponse | undefined;
  if (!result) {
    throw new ApiError('扩展后台没有响应，请重新加载插件', 0);
  }
  if (!result.ok) {
    throw new ApiError(
      result.message || '请求失败',
      result.status || 0,
      result.code,
    );
  }
  return new Response(result.text || '', {
    status: result.status,
    headers: { 'Content-Type': 'application/json' },
  });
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

export async function request<T>(
  path: string,
  options: RequestInit = {},
): Promise<T> {
  const response = isExtensionPage()
    ? await authorizedFetch(path, options)
    : await proxyFetch(path, options);
  const text = await response.text();
  let payload: ApiResult<T> | null = null;
  try {
    payload = text ? (JSON.parse(text) as ApiResult<T>) : null;
  } catch {
    payload = null;
  }
  if (!response.ok || !payload || payload.code !== 0) {
    throw new ApiError(
      payload?.message || `请求失败（${response.status}）`,
      response.status,
      payload?.code,
    );
  }
  return payload.data;
}

export async function getHealth(apiBaseUrl?: string): Promise<boolean> {
  const base = apiBaseUrl || (await getSettings()).apiBaseUrl;
  try {
    const response = await fetch(`${base}/health`, { headers: { 'X-Client': 'extension' } });
    const payload = (await response.json()) as ApiResult<unknown>;
    return response.ok && payload.code === 0;
  } catch {
    return false;
  }
}

export async function connectWithCode(code: string): Promise<TokenResponse> {
  const settings = await getSettings();
  const response = await fetch(`${settings.apiBaseUrl}/auth/extension-token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Client': 'extension' },
    body: JSON.stringify({
      code: code.trim().toUpperCase(),
      clientInfo: 'ShiYe Extension',
    }),
  });
  const payload = (await response.json().catch(() => null)) as ApiResult<TokenResponse> | null;
  if (!response.ok || !payload || payload.code !== 0) {
    throw new ApiError(
      payload?.message || `连接失败（${response.status}）`,
      response.status,
      payload?.code,
    );
  }
  await setAuth(payload.data);
  return payload.data;
}

export async function getMe(): Promise<UserSummary> {
  return request<UserSummary>('/users/me');
}

export async function getQuota(): Promise<Quota> {
  return request<Quota>('/usage/quota');
}

export async function getPluginSettings(): Promise<PluginSettings> {
  return request<PluginSettings>('/users/me/plugin-settings');
}

export async function updatePluginSettings(
  patch: PluginSettings,
): Promise<PluginSettings> {
  return request<PluginSettings>('/users/me/plugin-settings', {
    method: 'PUT',
    body: JSON.stringify(patch),
  });
}

export async function getConversations(
  page = 1,
  pageSize = 20,
): Promise<PageResult<Conversation>> {
  return request<PageResult<Conversation>>(
    `/conversations?page=${page}&pageSize=${pageSize}`,
  );
}

export async function getMessages(
  conversationId: string,
  pageSize = 100,
): Promise<PageResult<ChatMessage>> {
  return request<PageResult<ChatMessage>>(
    `/conversations/${conversationId}/messages?page=1&pageSize=${pageSize}&order=asc`,
  );
}

export async function renameConversation(
  conversationId: string,
  title: string,
): Promise<Conversation> {
  return request<Conversation>(`/conversations/${conversationId}`, {
    method: 'PATCH',
    body: JSON.stringify({ title }),
  });
}

export async function deleteConversation(conversationId: string): Promise<void> {
  await request<null>(`/conversations/${conversationId}`, { method: 'DELETE' });
}

export async function cancelChat(requestId: string): Promise<void> {
  await request<null>(`/chat/${requestId}/cancel`, {
    method: 'POST',
    body: '{}',
  });
}

export async function sendFeedback(
  messageId: string,
  rating: 'UP' | 'DOWN',
): Promise<void> {
  await request<null>(`/messages/${messageId}/feedback`, {
    method: 'POST',
    body: JSON.stringify({ rating }),
  });
}

export async function getFolders(): Promise<BookmarkFolder[]> {
  const data = await request<{ items: BookmarkFolder[] }>('/bookmark-folders');
  return data.items;
}

export async function getTags(): Promise<TagOption[]> {
  const data = await request<{ items: TagOption[] }>('/tags');
  return data.items;
}

export async function getTeams(): Promise<TeamOption[]> {
  return request<TeamOption[]>('/teams');
}

export async function getTeamTaxonomy(): Promise<TeamTaxonomyOptions> {
  return request<TeamTaxonomyOptions>('/teams/taxonomy');
}

export async function getArticle(articleId: string): Promise<{
  id: string;
  title: string;
  url?: string | null;
}> {
  return request(`/articles/${articleId}`);
}

export async function collectPage(payload: {
  url: string;
  title: string;
  content: string;
}): Promise<{ articleId: string; status: string; duplicate: boolean }> {
  return request('/articles/collect', {
    method: 'POST',
    headers: { 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ mode: 'CURRENT_PAGE', ...payload }),
  });
}

export async function getImportTasks(pageSize = 5): Promise<PageResult<ImportTask>> {
  return request<PageResult<ImportTask>>(`/bookmark-imports?page=1&pageSize=${pageSize}`);
}

export async function getImportItems(
  importId: string,
  page = 1,
  pageSize = 100,
): Promise<PageResult<ImportItem>> {
  return request<PageResult<ImportItem>>(
    `/bookmark-imports/${importId}/items?page=${page}&pageSize=${pageSize}`,
  );
}

export async function collectImportItem(
  importId: string,
  itemId: string,
  payload: { title: string; content: string },
): Promise<{ articleId: string; duplicate: boolean }> {
  return request<{ articleId: string; duplicate: boolean }>(
    `/bookmark-imports/${importId}/items/${itemId}/collect`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  );
}

export async function cancelImport(importId: string): Promise<void> {
  await request<null>(`/bookmark-imports/${importId}/cancel`, {
    method: 'POST',
    body: '{}',
  });
}

export async function retryImport(importId: string): Promise<{ retried: number }> {
  return request<{ retried: number }>(`/bookmark-imports/${importId}/retry`, {
    method: 'POST',
    body: '{}',
  });
}

export async function resumeImport(importId: string): Promise<{ status: string }> {
  return request<{ status: string }>(`/bookmark-imports/${importId}/resume`, {
    method: 'POST',
    body: '{}',
  });
}

export async function deleteImportTask(importId: string): Promise<void> {
  await request<null>(`/bookmark-imports/${importId}`, { method: 'DELETE' });
}

export async function cleanupImportHistory(): Promise<{ deleted: number }> {
  return request<{ deleted: number }>('/bookmark-imports/cleanup', {
    method: 'POST',
    body: '{}',
  });
}

export async function importBookmarksBatch(payload: {
  folder: {
    browser: string;
    folderId: string;
    folderPath: string;
    recursive: boolean;
  };
  items: Array<{ title: string; url: string; parentPath: string }>;
  importId?: string;
}): Promise<{ importId: string; status: string; total: number }> {
  return request<{ importId: string; status: string; total: number }>('/bookmark-imports', {
    method: 'POST',
    headers: { 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify(payload),
  });
}

export function apiBaseToWebBase(apiBaseUrl: string): string {
  return webBase(apiBaseUrl);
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

export async function streamChat(
  path: '/chat/stream' | '/chat/page-stream',
  payload: ChatRequest | PageChatRequest,
  handlers: StreamHandlers,
  signal: AbortSignal,
): Promise<void> {
  if (isExtensionPage()) {
    return streamChatDirect(path, payload, handlers, signal);
  }
  return streamChatViaBackground(path, payload, handlers, signal);
}

interface StreamPortMessage {
  type: 'meta' | 'delta' | 'citations' | 'usage' | 'done' | 'stream-error' | 'error' | 'end';
  data?: unknown;
  text?: string;
  message?: string;
  code?: string | number;
  status?: number;
}

function streamChatViaBackground(
  path: '/chat/stream' | '/chat/page-stream',
  payload: ChatRequest | PageChatRequest,
  handlers: StreamHandlers,
  signal: AbortSignal,
): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    let settled = false;
    const port = browser.runtime.connect({ name: 'shiye-api-stream' });
    const cleanup = () => {
      signal.removeEventListener('abort', onAbort);
      try {
        port.disconnect();
      } catch {
        // 端口已断开
      }
    };
    const finish = (callback: () => void) => {
      if (settled) return;
      settled = true;
      cleanup();
      callback();
    };
    const onAbort = () => {
      try {
        port.postMessage({ type: 'ABORT' });
      } catch {
        // 端口已断开
      }
      finish(() => reject(new DOMException('Aborted', 'AbortError')));
    };

    port.onMessage.addListener((message: StreamPortMessage) => {
      if (message.type === 'meta') {
        handlers.onMeta?.(message.data as ChatMeta);
      } else if (message.type === 'delta') {
        handlers.onDelta?.(message.text || '');
      } else if (message.type === 'citations') {
        handlers.onCitations?.(message.data as Citation[]);
      } else if (message.type === 'usage') {
        handlers.onUsage?.(message.data as ChatUsage);
      } else if (message.type === 'done') {
        handlers.onDone?.(message.data as ChatDone);
      } else if (message.type === 'stream-error') {
        handlers.onError?.(
          message.message || '回答失败',
          message.code === undefined ? undefined : String(message.code),
        );
      } else if (message.type === 'error') {
        finish(() => reject(
          new ApiError(
            message.message || '请求失败',
            message.status || 0,
            typeof message.code === 'number' ? message.code : undefined,
          ),
        ));
      } else if (message.type === 'end') {
        finish(resolve);
      }
    });
    port.onDisconnect.addListener(() => {
      finish(() => reject(new ApiError('扩展后台连接已断开，请重试', 0)));
    });
    signal.addEventListener('abort', onAbort, { once: true });
    port.postMessage({ type: 'START', path, payload });
  });
}

/** Background-only SSE implementation; content scripts use streamChat(). */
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
    const errorPayload = (await response.json().catch(() => null)) as
      | { message?: string; code?: number }
      | null;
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
