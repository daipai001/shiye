import { browser } from 'wxt/browser';
import { defineBackground } from 'wxt/utils/define-background';
import { ApiError } from '../src/lib/api';
import { authorizedFetch, requestDirect, streamChatDirect } from '../src/lib/background-api';
import { getSettings, DEFAULTS } from '../src/lib/storage';
import type { BookmarkNode } from '../src/lib/bookmarks';

const pendingSync = new Set<string>();
const syncQueue: BookmarkNode[] = [];
let syncQueueRunning = false;

const API_METHODS = new Set(['GET', 'POST', 'PUT', 'PATCH', 'DELETE']);

function normalizeApiBase(input: string): string {
  const url = new URL(input);
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    throw new Error('API 地址必须是 http/https');
  }
  return input.replace(/\/+$/, '');
}

export default defineBackground(() => {
  browser.runtime.onInstalled.addListener(async () => {
    const current = await browser.storage.local.get(Object.keys(DEFAULTS));
    await browser.storage.local.set({ ...DEFAULTS, ...current });
  });

  browser.runtime.onMessage.addListener((message, sender, sendResponse) => {
    if (sender?.id && sender.id !== browser.runtime.id) return false;
    if (message?.type === 'OPEN_OPTIONS') {
      void browser.runtime.openOptionsPage();
      sendResponse({ ok: true });
      return true;
    }
    if (message?.type === 'PING') {
      sendResponse({ ok: true, service: 'shiye-extension' });
      return true;
    }
    if (message?.type === 'OPEN_URL' && typeof message.url === 'string') {
      try {
        const url = new URL(message.url);
        if (url.protocol !== 'http:' && url.protocol !== 'https:') {
          sendResponse({ ok: false });
          return true;
        }
        void browser.tabs.create({ url: url.toString() });
        sendResponse({ ok: true });
      } catch {
        sendResponse({ ok: false });
      }
      return true;
    }
    if (message?.type === 'SHIYE_API_REQUEST') {
      const path = typeof message.path === 'string' ? message.path : '';
      const method = typeof message.method === 'string' ? message.method.toUpperCase() : 'GET';
      if (!path.startsWith('/') || !API_METHODS.has(method)) {
        sendResponse({ ok: false, status: 400, message: '非法 API 请求' });
        return true;
      }
      void (async () => {
        try {
          const response = await authorizedFetch(path, {
            method,
            headers: message.headers,
            body: typeof message.body === 'string' ? message.body : undefined,
          });
          const text = await response.text();
          sendResponse({ ok: true, status: response.status, text });
        } catch (error) {
          sendResponse({
            ok: false,
            status: error instanceof ApiError ? error.status : 0,
            message: error instanceof Error ? error.message : '请求失败',
            code: error instanceof ApiError ? error.code : undefined,
          });
        }
      })();
      return true;
    }
    if (message?.type === 'SHIYE_API_HEALTH') {
      void (async () => {
        const timeout = new AbortController();
        const timer = setTimeout(() => timeout.abort(), 8000);
        try {
          const settings = await getSettings();
          const response = await fetch(`${normalizeApiBase(settings.apiBaseUrl)}/health`, {
            headers: { 'X-Client': 'extension' },
            cache: 'no-store',
            signal: timeout.signal,
          });
          const payload = (await response.json().catch(() => null)) as
            | { code?: number }
            | null;
          sendResponse({ ok: response.ok && payload?.code === 0 });
        } catch {
          sendResponse({ ok: false });
        } finally {
          clearTimeout(timer);
        }
      })();
      return true;
    }
    return false;
  });

  browser.runtime.onConnect.addListener((port) => {
    if (port.name !== 'shiye-api-stream') return;
    let controller: AbortController | null = null;
    const safePost = (payload: unknown) => {
      try {
        port.postMessage(payload);
      } catch {
        // port 已断开
      }
    };

    port.onMessage.addListener((message) => {
      if (message?.type === 'START') {
        if (controller) return;
        if (message.path !== '/chat/stream' && message.path !== '/chat/page-stream') {
          safePost({ type: 'error', message: '不支持的请求类型' });
          return;
        }
        controller = new AbortController();
        const active = controller;
        const finish = () => {
          if (controller === active) controller = null;
        };
        void streamChatDirect(message.path, message.payload, {
          onMeta: (data) => safePost({ type: 'meta', data }),
          onDelta: (text) => safePost({ type: 'delta', text }),
          onCitations: (data) => safePost({ type: 'citations', data }),
          onUsage: (data) => safePost({ type: 'usage', data }),
          onDone: (data) => safePost({ type: 'done', data }),
          onError: (errorMessage, code) => safePost({
            type: 'stream-error',
            message: errorMessage,
            code,
          }),
        }, active.signal).then(() => {
          finish();
          safePost({ type: 'end' });
        }).catch((error) => {
          finish();
          if (active.signal.aborted) {
            safePost({ type: 'end' });
            return;
          }
          safePost({
            type: 'error',
            message: error instanceof Error ? error.message : '请求失败',
            status: error instanceof ApiError ? error.status : 0,
            code: error instanceof ApiError ? error.code : undefined,
          });
        });
      } else if (message?.type === 'ABORT') {
        controller?.abort();
      }
    });

    port.onDisconnect.addListener(() => {
      controller?.abort();
    });
  });

  async function getBookmark(id: string): Promise<BookmarkNode | null> {
    try {
      const nodes = (await browser.bookmarks.get(id)) as unknown as BookmarkNode[];
      return nodes[0] || null;
    } catch {
      return null;
    }
  }

  async function isUnderFolder(parentId: string | undefined, folderId: string): Promise<boolean> {
    if (!folderId || folderId === '0') return true;
    let current = parentId;
    while (current) {
      if (current === folderId) return true;
      const node = await getBookmark(current);
      current = node?.parentId;
    }
    return false;
  }

  async function findActiveImport(folderPath: string): Promise<string | null> {
    const page = await requestDirect<{
      items: Array<{ id: string; folderPath: string; status: string }>;
    }>('/bookmark-imports?page=1&pageSize=50');
    const active = page.items.find((item) => (
      item.folderPath === folderPath
      && (item.status === 'PENDING' || item.status === 'RUNNING')
    ));
    return active?.id || null;
  }

  async function postBookmark(
    folder: {
      browser: string;
      folderId: string;
      folderPath: string;
      recursive: boolean;
    },
    bookmark: BookmarkNode,
  ) {
    const payload = {
      folder,
      items: [
        {
          title: bookmark.title || bookmark.url,
          url: bookmark.url,
          parentPath: folder.folderPath || '',
        },
      ],
    };
    const send = (importId?: string) => requestDirect('/bookmark-imports', {
      method: 'POST',
      headers: { 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify(importId ? { ...payload, importId } : payload),
    });
    try {
      await send();
    } catch (error) {
      if (!(error instanceof ApiError) || error.code !== 40903) throw error;
      const activeId = await findActiveImport(folder.folderPath);
      if (!activeId) throw error;
      await send(activeId);
    }
  }

  async function deleteArticle(url: string) {
    await requestDirect('/articles/delete-by-url', {
      method: 'POST',
      body: JSON.stringify({ url }),
    });
  }

  async function syncBookmark(bookmark: BookmarkNode | null) {
    const url = bookmark?.url;
    if (!bookmark || !url || !/^https?:\/\//i.test(url)) return;
    const settings = await getSettings();
    const folder = settings.autoSyncFolder;
    if (!settings.autoSyncEnabled || !folder || !settings.shiyeAccessToken) return;
    if (!(await isUnderFolder(bookmark.parentId, folder.folderId))) return;
    if (pendingSync.has(bookmark.id)) return;
    pendingSync.add(bookmark.id);
    try {
      await postBookmark(folder, bookmark);
    } catch (error) {
      console.warn('[shiye] auto sync failed:', error);
    } finally {
      pendingSync.delete(bookmark.id);
    }
  }

  async function syncRemovedBookmark(bookmark: BookmarkNode | null, parentId?: string) {
    const url = bookmark?.url;
    if (!bookmark || !url || !/^https?:\/\//i.test(url)) return;
    const settings = await getSettings();
    const folder = settings.autoSyncFolder;
    if (!settings.autoSyncEnabled || !folder || !settings.shiyeAccessToken) return;
    if (!(await isUnderFolder(parentId, folder.folderId))) return;
    try {
      await deleteArticle(url);
    } catch (error) {
      console.warn('[shiye] delete sync failed:', error);
    }
  }

  function enqueueSync(bookmark: BookmarkNode | null) {
    if (!bookmark) return;
    syncQueue.push(bookmark);
    void runSyncQueue();
  }

  async function runSyncQueue() {
    if (syncQueueRunning) return;
    syncQueueRunning = true;
    try {
      while (syncQueue.length) {
        const next = syncQueue.shift();
        if (next) await syncBookmark(next);
      }
    } finally {
      syncQueueRunning = false;
    }
  }

  browser.bookmarks.onCreated.addListener((_id, bookmark) => {
    enqueueSync(bookmark as unknown as BookmarkNode);
  });
  browser.bookmarks.onChanged.addListener((id) => {
    void getBookmark(id).then(enqueueSync);
  });
  browser.bookmarks.onMoved.addListener((id) => {
    void getBookmark(id).then(enqueueSync);
  });
  browser.bookmarks.onRemoved.addListener((_id, removeInfo) => {
    void syncRemovedBookmark(
      removeInfo?.node as unknown as BookmarkNode,
      removeInfo?.parentId,
    );
  });
});
