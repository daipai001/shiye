import { computed, ref, type Ref } from 'vue';
import { browser } from 'wxt/browser';
import { collectImportItem, getImportItems } from '../../src/lib/api';
import type { ImportItem, ImportTask } from '../../src/lib/types';
import { ApiError } from '../../src/lib/api-error';

const FAILED_ITEM_PAGE_SIZE = 100;
const MAX_FAILED_ITEM_PAGES = 5;

export interface BrowserFallbackOptions {
  confirm: (message: string, title: string) => Promise<boolean>;
  notify: (text: string, type: 'ok' | 'error') => void;
  errorText: (ex: unknown) => string;
  refreshTasks: () => Promise<void>;
  refreshTaskItems: (importId: string) => Promise<void>;
  taskDetail: Ref<ImportTask | null>;
}

export function useBrowserFallback(options: BrowserFallbackOptions) {
  const fallbackRunning = ref(false);
  const fallbackTaskId = ref<string | null>(null);
  const fallbackCancel = ref(false);
  const fallbackProgress = ref({
    done: 0,
    total: 0,
    success: 0,
    failed: 0,
    current: '',
  });
  const fallbackMessage = ref('');
  const fallbackResult = ref('');
  const pendingAutoFallbackTaskId = ref<string | null>(null);

  const fallbackPercent = computed(() => {
    if (!fallbackProgress.value.total) return '0%';
    return `${Math.round((fallbackProgress.value.done / fallbackProgress.value.total) * 100)}%`;
  });

  function sleep(ms: number): Promise<void> {
    return new Promise((resolve) => window.setTimeout(resolve, ms));
  }

  async function loadFailedItems(importId: string): Promise<ImportItem[]> {
    const failed: ImportItem[] = [];
    for (let page = 1; page <= MAX_FAILED_ITEM_PAGES; page += 1) {
      const data = await getImportItems(importId, page, FAILED_ITEM_PAGE_SIZE);
      failed.push(...data.items.filter((item) => item.status === 'FAILED'));
      if (failed.length >= data.total || data.items.length < FAILED_ITEM_PAGE_SIZE) break;
    }
    return failed;
  }

  async function waitForTabReady(tabId: number): Promise<void> {
    for (let attempt = 0; attempt < 40; attempt += 1) {
      try {
        const tab = await browser.tabs.get(tabId);
        if (tab.status === 'complete') return;
      } catch {
        // 标签页可能已被关闭
      }
      await sleep(500);
    }
  }

  async function extractFromTab(tabId: number): Promise<{
    url: string;
    title: string;
    content: string;
  }> {
    await waitForTabReady(tabId);
    for (let attempt = 0; attempt < 4; attempt += 1) {
      try {
        const response = (await browser.tabs.sendMessage(tabId, {
          type: 'EXTRACT_PAGE',
        })) as
          | {
              ok?: boolean;
              url?: string;
              title?: string;
              content?: string;
            }
          | undefined;
        if (response?.ok && (response.content || '').trim().length >= 50) {
          return {
            url: response.url || '',
            title: response.title || '',
            content: response.content || '',
          };
        }
      } catch {
        // content script 可能还没注入，稍后重试
      }
      await sleep(800);
    }
    throw new Error('没有提取到有效正文');
  }

  async function collectWithRetry(
    importId: string,
    itemId: string,
    payload: { title: string; content: string },
  ): Promise<void> {
    try {
      await collectImportItem(importId, itemId, payload);
    } catch (ex) {
      if (ex instanceof ApiError && (ex.status === 429 || ex.code === 42901)) {
        await sleep(2500);
        await collectImportItem(importId, itemId, payload);
        return;
      }
      throw ex;
    }
  }

  async function startBrowserFallback(task: ImportTask, auto = false) {
    if (fallbackRunning.value) return;
    if (!auto) {
      const confirmed = await options.confirm(
        `将依次在后台打开 ${task.failed} 个失败页面并抓取正文，可能需要几分钟。请保持此设置页打开，确定继续？`,
        '浏览器兜底',
      );
      if (!confirmed) return;
    }
    pendingAutoFallbackTaskId.value = null;
    fallbackRunning.value = true;
    fallbackCancel.value = false;
    fallbackTaskId.value = task.id;
    fallbackProgress.value = {
      done: 0,
      total: 0,
      success: 0,
      failed: 0,
      current: '',
    };
    fallbackMessage.value = '正在读取失败条目…';
    fallbackResult.value = '';
    try {
      const failed = await loadFailedItems(task.id);
      fallbackProgress.value.total = failed.length;
      if (!failed.length) {
        fallbackResult.value = '没有可兜底的失败条目。';
        return;
      }
      for (let index = 0; index < failed.length; index += 1) {
        if (fallbackCancel.value) break;
        const item = failed[index];
        if (!item) continue;
        fallbackProgress.value.current = item.title || item.url;
        fallbackMessage.value = `正在抓取 ${index + 1} / ${failed.length}：${fallbackProgress.value.current}`;
        let tabId: number | undefined;
        try {
          const tab = await browser.tabs.create({ url: item.url, active: false });
          tabId = tab.id;
          if (!tabId) throw new Error('无法打开标签页');
          const extracted = await extractFromTab(tabId);
          if (
            /login|signin|passport/i.test(extracted.url) &&
            !/login|signin|passport/i.test(item.url)
          ) {
            throw new Error('页面跳转到登录页');
          }
          await collectWithRetry(task.id, item.id, {
            title: extracted.title || item.title || item.url,
            content: extracted.content,
          });
          fallbackProgress.value.success += 1;
        } catch (ex) {
          fallbackProgress.value.failed += 1;
          fallbackMessage.value = `${index + 1} / ${failed.length} 失败：${options.errorText(ex)}`;
        } finally {
          if (tabId) {
            try {
              await browser.tabs.remove(tabId);
            } catch {
              // 标签页已关闭
            }
          }
          fallbackProgress.value.done += 1;
          await sleep(250);
        }
      }
      fallbackResult.value = fallbackCancel.value
        ? `已停止：成功 ${fallbackProgress.value.success}，失败 ${fallbackProgress.value.failed}。`
        : `浏览器兜底完成：成功 ${fallbackProgress.value.success}，失败 ${fallbackProgress.value.failed}，共 ${fallbackProgress.value.total} 条。`;
      options.notify(fallbackResult.value, fallbackProgress.value.failed ? 'error' : 'ok');
      await options.refreshTasks();
      if (options.taskDetail.value?.id === task.id) {
        await options.refreshTaskItems(task.id);
      }
    } catch (ex) {
      fallbackResult.value = `浏览器兜底失败：${options.errorText(ex)}`;
      options.notify(fallbackResult.value, 'error');
    } finally {
      fallbackRunning.value = false;
      fallbackMessage.value = '';
    }
  }

  function cancelBrowserFallback() {
    fallbackCancel.value = true;
  }

  function scheduleAutoFallback(importId: string) {
    pendingAutoFallbackTaskId.value = importId;
  }

  function resetFallback() {
    fallbackTaskId.value = null;
    fallbackResult.value = '';
  }

  return {
    fallbackRunning,
    fallbackTaskId,
    fallbackCancel,
    fallbackProgress,
    fallbackMessage,
    fallbackResult,
    pendingAutoFallbackTaskId,
    fallbackPercent,
    startBrowserFallback,
    cancelBrowserFallback,
    scheduleAutoFallback,
    resetFallback,
  };
}
