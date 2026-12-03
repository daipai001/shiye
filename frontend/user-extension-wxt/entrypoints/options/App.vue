<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, toRaw } from 'vue';
import { ElMessageBox } from 'element-plus';
import { browser } from 'wxt/browser';
import {
  ApiError,
  cancelImport,
  connectWithCode,
  getFolders,
  getHealth,
  getImportItems,
  getImportTasks,
  getMe,
  getPluginSettings,
  getQuota,
  getTags,
  importBookmarksBatch,
  collectImportItem,
  cleanupImportHistory,
  deleteImportTask,
  resumeImport,
  retryImport,
  updatePluginSettings,
} from '../../src/lib/api';
import {
  clearAuth,
  DEFAULT_API,
  getSettings,
  updateSettings,
  webBase,
  type ExtensionSettings,
} from '../../src/lib/storage';
import {
  chunkLinks,
  collectLinks,
  detectBrowser,
  flattenFolders,
  loadBookmarkTree,
  type BookmarkLink,
  type BrowserBookmarkFolder,
} from '../../src/lib/bookmarks';
import type {
  BookmarkFolder,
  ImportItem,
  ImportTask,
  PluginSettings,
  Quota,
  TagOption,
  UserSummary,
} from '../../src/lib/types';

const version = browser.runtime.getManifest().version;
const settings = ref<ExtensionSettings | null>(null);
const me = ref<UserSummary | null>(null);
const quota = ref<Quota | null>(null);
const connected = computed(() => Boolean(settings.value?.shiyeAccessToken));

const authCode = ref('');
const connecting = ref(false);
const apiBaseInput = ref(DEFAULT_API);
const notice = ref('');
const noticeType = ref<'ok' | 'error'>('ok');

const pref = ref<PluginSettings>({
  ballEnabled: true,
  defaultMode: 'LIBRARY',
  defaultScope: 'ALL',
  defaultScopeId: null,
  shortcut: null,
  siteBlacklist: [],
});
const shortcutInput = ref('');
const blacklistText = ref('');
const savingPrefs = ref(false);

const serverFolders = ref<BookmarkFolder[]>([]);
const tags = ref<TagOption[]>([]);

const browserFolders = ref<BrowserBookmarkFolder[]>([]);
const selectedFolderId = ref('');
const recursive = ref(true);
const readingBookmarks = ref(false);
const autoSyncEnabled = ref(false);
const importing = ref(false);
const browserFallbackAuto = ref(false);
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
const importProgress = ref({ done: 0, total: 0 });
const importMessage = ref('');
const importResult = ref('');
const activeTaskId = ref<string | null>(null);

const tasks = ref<ImportTask[]>([]);
const showAllTasks = ref(false);
const taskDetail = ref<ImportTask | null>(null);
const taskItems = ref<ImportItem[]>([]);
const taskItemsLoading = ref(false);

let noticeTimer: number | null = null;
let pollTimer: number | null = null;

const ACTIVE_STATUSES = new Set(['PENDING', 'RUNNING', 'PAUSED']);

const selectedFolder = computed(() => {
  return browserFolders.value.find((folder) => folder.id === selectedFolderId.value) || null;
});

const previewLinks = computed<BookmarkLink[]>(() => {
  if (!selectedFolder.value) return [];
  return collectLinks(selectedFolder.value, recursive.value);
});

const previewHint = computed(() => {
  if (!selectedFolder.value) return '先选择一个书签文件夹。';
  if (!previewLinks.value.length) return '当前范围没有可导入的 http/https 链接。';
  return `本次将导入 ${previewLinks.value.length} 条链接${recursive.value ? '（含子文件夹）' : '（仅当前层）'}。`;
});

const selectedFolderTasks = computed(() => {
  const folder = selectedFolder.value;
  if (!folder) return [];
  return tasks.value.filter((task) => (
    task.folderPath === folder.path
    || task.folderPath.endsWith(folder.path)
    || folder.path.endsWith(task.folderPath)
  ));
});

const selectedFolderRunningTask = computed(() => {
  return selectedFolderTasks.value.find((task) => (
    task.status === 'PENDING' || task.status === 'RUNNING'
  )) || null;
});

const selectedFolderPausedTask = computed(() => {
  return selectedFolderTasks.value.find((task) => task.status === 'PAUSED') || null;
});

const displayTask = computed(() => {
  if (activeTaskId.value) {
    const task = tasks.value.find((item) => item.id === activeTaskId.value);
    if (task) return task;
  }
  return selectedFolderTasks.value[0] || null;
});

const taskDone = computed(() => {
  const task = displayTask.value;
  if (!task) return 0;
  return task.success + task.failed + task.skipped;
});

const taskPercent = computed(() => {
  const task = displayTask.value;
  if (!task || !task.total) return '0%';
  return `${Math.min(100, Math.round((taskDone.value / task.total) * 100))}%`;
});

const fallbackPercent = computed(() => {
  if (!fallbackProgress.value.total) return '0%';
  return `${Math.round((fallbackProgress.value.done / fallbackProgress.value.total) * 100)}%`;
});

const visibleTasks = computed(() => {
  if (showAllTasks.value) return tasks.value;
  const seen = new Set<string>();
  return tasks.value.filter((task) => {
    if (seen.has(task.folderPath)) return false;
    seen.add(task.folderPath);
    return true;
  });
});

function canBrowserFallback(task: ImportTask): boolean {
  return task.failed > 0
    && !ACTIVE_STATUSES.has(task.status)
    && !fallbackRunning.value;
}

const canImport = computed(() => {
  return connected.value
    && Boolean(selectedFolder.value)
    && previewLinks.value.length > 0
    && !importing.value
    && !selectedFolderRunningTask.value
    && !selectedFolderPausedTask.value;
});

const progressPercent = computed(() => {
  if (!importProgress.value.total) return '0%';
  return `${Math.round((importProgress.value.done / importProgress.value.total) * 100)}%`;
});

const initial = computed(() => {
  const text = me.value?.displayName || me.value?.email || '拾';
  return text.slice(0, 1).toUpperCase();
});

async function confirmAction(
  message: string,
  title = '确认',
  type: 'warning' | 'info' = 'warning',
): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type,
    });
    return true;
  } catch {
    return false;
  }
}

function flash(text: string, type: 'ok' | 'error' = 'ok') {
  notice.value = text;
  noticeType.value = type;
  if (noticeTimer) window.clearTimeout(noticeTimer);
  noticeTimer = window.setTimeout(() => {
    notice.value = '';
  }, 6000);
}

function errorText(ex: unknown): string {
  if (ex instanceof ApiError) return ex.message;
  if (ex instanceof Error) return ex.message;
  return '操作失败，请稍后重试。';
}

function formatDate(value?: string | null): string {
  if (!value) return '';
  const text = String(value);
  const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(text);
  const date = new Date(hasZone ? text : `${text}Z`);
  if (Number.isNaN(date.getTime())) return text.replace('T', ' ').slice(0, 16);
  return date.toLocaleString('zh-CN', { hour12: false });
}

function formatNumber(value: number): string {
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(1)}m`;
  if (value >= 1_000) return `${(value / 1_000).toFixed(1)}k`;
  return String(value);
}

function formatCost(value?: number): string {
  return `¥${Number(value || 0).toFixed(4)}`;
}

function statusLabel(status: string): string {
  const labels: Record<string, string> = {
    PENDING: '排队中',
    RUNNING: '导入中',
    PAUSED: '已暂停',
    DONE: '已完成',
    COMPLETED: '已完成',
    FAILED: '失败',
    CANCELLED: '已取消',
    SUCCESS: '成功',
    SKIPPED: '跳过',
    READY: '就绪',
  };
  return labels[status] || status;
}

function statusTone(status: string): string {
  if (['DONE', 'COMPLETED', 'SUCCESS', 'READY'].includes(status)) return 'ok';
  if (['FAILED', 'CANCELLED'].includes(status)) return 'bad';
  if (['PENDING', 'RUNNING', 'PAUSED'].includes(status)) return 'busy';
  return '';
}

async function loadLocal() {
  settings.value = await getSettings();
  apiBaseInput.value = settings.value.apiBaseUrl;
  autoSyncEnabled.value = settings.value.autoSyncEnabled;
  browserFallbackAuto.value = settings.value.browserFallbackEnabled;
}

async function onAutoFallbackChange() {
  await updateSettings({
    browserFallbackEnabled: browserFallbackAuto.value,
  });
  await loadLocal();
}

async function loadAll() {
  await loadLocal();
  if (!settings.value?.shiyeAccessToken) {
    me.value = null;
    quota.value = null;
    return;
  }
  try {
    me.value = await getMe();
    // Firefox storage.local uses structured clone and rejects Vue reactive proxies.
    await updateSettings({ shiyeUser: toRaw(me.value) });
  } catch (ex) {
    me.value = null;
    await loadLocal();
    if (!settings.value?.shiyeAccessToken) {
      flash(errorText(ex), 'error');
      return;
    }
  }
  await refreshServerData();
  await loadTasks();
}

async function refreshServerData() {
  if (!connected.value) return;
  const results = await Promise.allSettled([
    getPluginSettings(),
    getQuota(),
    getFolders(),
    getTags(),
  ]);
  const [pluginResult, quotaResult, folderResult, tagResult] = results;
  if (pluginResult.status === 'fulfilled') {
    applyPluginSettings(pluginResult.value);
  }
  if (quotaResult.status === 'fulfilled') {
    quota.value = quotaResult.value;
  }
  if (folderResult.status === 'fulfilled') {
    serverFolders.value = folderResult.value;
  }
  if (tagResult.status === 'fulfilled') {
    tags.value = tagResult.value;
  }
  settings.value = await getSettings();
  if (!settings.value.shiyeAccessToken) {
    me.value = null;
  }
}

function applyPluginSettings(plugin: PluginSettings) {
  pref.value = {
    ballEnabled: plugin.ballEnabled !== false,
    defaultMode: plugin.defaultMode || 'LIBRARY',
    defaultScope: plugin.defaultScope || 'ALL',
    defaultScopeId: plugin.defaultScopeId ?? null,
    shortcut: plugin.shortcut ?? null,
    siteBlacklist: Array.isArray(plugin.siteBlacklist) ? plugin.siteBlacklist : [],
  };
  shortcutInput.value = plugin.shortcut || '';
  blacklistText.value = (plugin.siteBlacklist || []).join('\n');
}

const BUILTIN_ORIGINS = new Set([
  'https://shiye.myhyw.asia/*',
  'http://localhost:18080/*',
  'http://127.0.0.1:18080/*',
]);

async function saveApiBase(notify = true): Promise<boolean> {
  const base = apiBaseInput.value.trim().replace(/\/+$/, '');
  let origin = '';
  try {
    const url = new URL(base);
    if (!/^https?:$/.test(url.protocol)) throw new Error('bad protocol');
    origin = `${url.protocol}//${url.host}/*`;
  } catch {
    flash('API 地址必须是有效的 http/https URL', 'error');
    return false;
  }
  if (!BUILTIN_ORIGINS.has(origin)) {
    try {
      const granted = await browser.permissions.request({ origins: [origin] });
      if (!granted) {
        flash('需要授权访问该 API 域名才能保存', 'error');
        return false;
      }
    } catch {
      flash('当前浏览器不支持授权这个 API 域名', 'error');
      return false;
    }
  }
  await updateSettings({ apiBaseUrl: base });
  await loadLocal();
  apiBaseInput.value = base;
  if (notify) {
    const ok = await getHealth(base);
    flash(
      ok ? 'API 地址已保存，后端连接正常' : 'API 地址已保存，但后端没有响应',
      ok ? 'ok' : 'error',
    );
  }
  if (me.value) await loadAll();
  return true;
}

async function resetApiBase() {
  apiBaseInput.value = DEFAULT_API;
  await saveApiBase(true);
}

async function connect() {
  if (!authCode.value.trim() || connecting.value) return;
  if (apiBaseInput.value.trim() !== settings.value?.apiBaseUrl) {
    const saved = await saveApiBase(false);
    if (!saved) return;
  }
  connecting.value = true;
  try {
    const token = await connectWithCode(authCode.value);
    authCode.value = '';
    flash(`连接成功，欢迎回来，${token.user.displayName || token.user.email}`, 'ok');
    await loadAll();
    await readBookmarks();
  } catch (ex) {
    flash(errorText(ex), 'error');
  } finally {
    connecting.value = false;
  }
}

async function disconnect() {
  if (!(await confirmAction('确定断开当前账号？本地令牌会被清除。', '断开账号'))) return;
  await clearAuth();
  me.value = null;
  quota.value = null;
  tasks.value = [];
  taskDetail.value = null;
  await loadLocal();
  flash('已断开账号', 'ok');
}

function openPluginPage() {
  const base = settings.value?.apiBaseUrl || DEFAULT_API;
  void browser.tabs.create({ url: `${webBase(base)}/plugin` });
}

function onPrefScopeChange() {
  pref.value.defaultScopeId = null;
}

async function savePreferences() {
  if (!connected.value) {
    flash('请先连接账号', 'error');
    return;
  }
  if (pref.value.defaultScope !== 'ALL' && !pref.value.defaultScopeId) {
    flash('请选择默认文件夹或标签', 'error');
    return;
  }
  savingPrefs.value = true;
  try {
    const blacklist = Array.from(new Set(
      blacklistText.value
        .split(/\r?\n/)
        .map((line) => line.trim().toLowerCase().slice(0, 255))
        .filter(Boolean),
    ));
    const updated = await updatePluginSettings({
      ballEnabled: pref.value.ballEnabled,
      defaultMode: pref.value.defaultMode,
      defaultScope: pref.value.defaultScope,
      defaultScopeId: pref.value.defaultScope === 'ALL'
        ? null : pref.value.defaultScopeId,
      shortcut: shortcutInput.value.trim() || null,
      siteBlacklist: blacklist,
    });
    applyPluginSettings(updated);
    await updateSettings({ ballEnabled: updated.ballEnabled });
    await loadLocal();
    flash('插件偏好已保存', 'ok');
  } catch (ex) {
    flash(errorText(ex), 'error');
  } finally {
    savingPrefs.value = false;
  }
}

async function readBookmarks() {
  if (readingBookmarks.value) return;
  readingBookmarks.value = true;
  try {
    const tree = await loadBookmarkTree();
    browserFolders.value = flattenFolders(tree);
    const stored = settings.value?.autoSyncFolder;
    const preferred = stored
      ? browserFolders.value.find((folder) => folder.id === stored.folderId)
      : undefined;
    const fallback = browserFolders.value.find((folder) => folder.count > 0 && folder.depth <= 1)
      || browserFolders.value.find((folder) => folder.count > 0)
      || browserFolders.value[0];
    selectedFolderId.value = preferred?.id || fallback?.id || '';
    activeTaskId.value = null;
    if (autoSyncEnabled.value) await persistAutoSync();
    flash(`已读取 ${browserFolders.value.length} 个书签文件夹`, 'ok');
  } catch (ex) {
    flash(`读取书签失败：${errorText(ex)}`, 'error');
  } finally {
    readingBookmarks.value = false;
  }
}

function selectFolder(folder: BrowserBookmarkFolder) {
  selectedFolderId.value = folder.id;
  activeTaskId.value = null;
  if (autoSyncEnabled.value) void persistAutoSync();
}

function onRecursiveChange() {
  if (autoSyncEnabled.value) void persistAutoSync();
}

async function persistAutoSync() {
  const folder = selectedFolder.value;
  if (autoSyncEnabled.value && (!connected.value || !folder)) {
    autoSyncEnabled.value = false;
    flash('先连接账号并选择文件夹，再开启自动同步', 'error');
    return;
  }
  await updateSettings({
    autoSyncEnabled: autoSyncEnabled.value,
    autoSyncFolder: autoSyncEnabled.value && folder
      ? {
          browser: detectBrowser(),
          folderId: folder.id.slice(0, 128),
          folderPath: folder.path.slice(0, 512),
          recursive: recursive.value,
        }
      : null,
  });
  await loadLocal();
}

async function startImport() {
  if (!connected.value) {
    flash('请先连接账号', 'error');
    return;
  }
  const folder = selectedFolder.value;
  if (!folder) {
    flash('请先选择书签文件夹', 'error');
    return;
  }
  if (selectedFolderPausedTask.value) {
    flash('该文件夹有暂停的导入任务，请先在下方恢复或取消', 'error');
    return;
  }
  if (selectedFolderRunningTask.value) {
    flash('当前文件夹正在导入，请等待任务完成', 'error');
    return;
  }
  const links = previewLinks.value;
  if (!links.length) {
    flash('当前范围没有可导入的链接', 'error');
    return;
  }
  importing.value = true;
  importResult.value = '';
  importProgress.value = { done: 0, total: links.length };
  importMessage.value = '';
  try {
    const browserName = detectBrowser();
    const batches = chunkLinks(links, 50);
    let importId: string | undefined;
    activeTaskId.value = null;
    for (const batch of batches) {
      const data = await importBookmarksBatch({
        folder: {
          browser: browserName,
          folderId: folder.id.slice(0, 128),
          folderPath: folder.path.slice(0, 512),
          recursive: recursive.value,
        },
        items: batch.map((link) => ({
          title: link.title.slice(0, 512),
          url: link.url.slice(0, 2048),
          parentPath: link.parentPath.slice(0, 512),
        })),
        importId,
      });
      importId = data.importId;
      activeTaskId.value = importId;
      importProgress.value.done += batch.length;
      importMessage.value = `已提交 ${importProgress.value.done} / ${links.length} 条…`;
      await new Promise((resolve) => window.setTimeout(resolve, 50));
    }
    if (browserFallbackAuto.value && importId) {
      pendingAutoFallbackTaskId.value = importId;
    }
    importResult.value = `已提交 ${links.length} 条链接，后台正在抓取和索引。`;
    flash(importResult.value, 'ok');
    await Promise.all([loadTasks(), refreshServerData()]);
  } catch (ex) {
    if (ex instanceof ApiError && ex.code === 40905) {
      importResult.value = '这批书签已经全部导入过，没有需要新增的内容。';
      flash(importResult.value, 'ok');
    } else {
      importResult.value = `导入失败：${errorText(ex)}`;
      flash(importResult.value, 'error');
    }
    await loadTasks();
  } finally {
    importing.value = false;
  }
}

async function loadTasks() {
  if (!connected.value) {
    tasks.value = [];
    return;
  }
  try {
    const page = await getImportTasks(10);
    tasks.value = page.items;
  } catch {
    tasks.value = [];
  }
}

async function loadTaskItems(importId: string) {
  taskItemsLoading.value = true;
  try {
    const page = await getImportItems(importId, 1, 100);
    taskItems.value = page.items;
  } catch {
    taskItems.value = [];
  } finally {
    taskItemsLoading.value = false;
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => window.setTimeout(resolve, ms));
}

async function loadFailedItems(importId: string): Promise<ImportItem[]> {
  const failed: ImportItem[] = [];
  for (let page = 1; page <= 5; page += 1) {
    const data = await getImportItems(importId, page, 100);
    failed.push(...data.items.filter((item) => item.status === 'FAILED'));
    if (failed.length >= data.total || data.items.length < 100) break;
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
      })) as {
        ok?: boolean;
        url?: string;
        title?: string;
        content?: string;
      } | undefined;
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
    const confirmed = await confirmAction(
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
          /login|signin|passport/i.test(extracted.url)
          && !/login|signin|passport/i.test(item.url)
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
        fallbackMessage.value = `${index + 1} / ${failed.length} 失败：${errorText(ex)}`;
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
    flash(fallbackResult.value, fallbackProgress.value.failed ? 'error' : 'ok');
    await loadTasks();
    if (taskDetail.value?.id === task.id) await loadTaskItems(task.id);
  } catch (ex) {
    fallbackResult.value = `浏览器兜底失败：${errorText(ex)}`;
    flash(fallbackResult.value, 'error');
  } finally {
    fallbackRunning.value = false;
    fallbackMessage.value = '';
  }
}

function cancelBrowserFallback() {
  fallbackCancel.value = true;
}

async function toggleTask(task: ImportTask) {
  if (taskDetail.value?.id === task.id) {
    taskDetail.value = null;
    taskItems.value = [];
    return;
  }
  taskDetail.value = task;
  taskItems.value = [];
  await loadTaskItems(task.id);
}

function canCancel(task: ImportTask): boolean {
  return ACTIVE_STATUSES.has(task.status);
}

function canRetry(task: ImportTask): boolean {
  return !ACTIVE_STATUSES.has(task.status) && task.failed > 0;
}

function canDeleteTask(task: ImportTask): boolean {
  return !ACTIVE_STATUSES.has(task.status);
}

async function deleteTask(task: ImportTask) {
  if (fallbackRunning.value) {
    flash('浏览器兜底进行中，请先停止再删除任务', 'error');
    return;
  }
  const confirmed = await confirmAction(
    `删除任务 #${task.id} 的导入记录？已经导入的资料不会被删除。`,
    '删除导入记录',
  );
  if (!confirmed) return;
  try {
    await deleteImportTask(task.id);
    if (taskDetail.value?.id === task.id) {
      taskDetail.value = null;
      taskItems.value = [];
    }
    if (activeTaskId.value === task.id) activeTaskId.value = null;
    if (fallbackTaskId.value === task.id) {
      fallbackTaskId.value = null;
      fallbackResult.value = '';
    }
    await loadTasks();
    flash(`已删除任务 #${task.id} 的导入记录`, 'ok');
  } catch (ex) {
    flash(errorText(ex), 'error');
  }
}

async function cleanupHistoryTasks() {
  if (fallbackRunning.value) {
    flash('浏览器兜底进行中，请先停止再清理历史任务', 'error');
    return;
  }
  const confirmed = await confirmAction(
    '清理所有已完成、失败和已取消的导入任务记录？已经导入的资料不会被删除，正在运行的任务会保留。',
    '清理历史任务',
  );
  if (!confirmed) return;
  try {
    const result = await cleanupImportHistory();
    taskDetail.value = null;
    taskItems.value = [];
    activeTaskId.value = null;
    fallbackTaskId.value = null;
    fallbackResult.value = '';
    await loadTasks();
    flash(
      result.deleted > 0
        ? `已清理 ${result.deleted} 条历史导入任务`
        : '没有可清理的历史导入任务',
      'ok',
    );
  } catch (ex) {
    flash(errorText(ex), 'error');
  }
}

async function cancelTask(task: ImportTask) {
  if (!(await confirmAction(`取消导入任务 #${task.id}？未处理的条目会标记为跳过。`, '取消导入'))) return;
  try {
    await cancelImport(task.id);
    flash(`任务 #${task.id} 已取消`, 'ok');
    await loadTasks();
    if (taskDetail.value?.id === task.id) await loadTaskItems(task.id);
  } catch (ex) {
    flash(errorText(ex), 'error');
  }
}

async function retryTask(task: ImportTask) {
  try {
    const data = await retryImport(task.id);
    flash(`已重新入队 ${data.retried} 条失败项`, 'ok');
    await loadTasks();
    if (taskDetail.value?.id === task.id) await loadTaskItems(task.id);
  } catch (ex) {
    flash(errorText(ex), 'error');
  }
}

async function resumeTask(task: ImportTask) {
  try {
    await resumeImport(task.id);
    flash(`任务 #${task.id} 已恢复`, 'ok');
    await loadTasks();
  } catch (ex) {
    flash(errorText(ex), 'error');
  }
}

async function pollTasks() {
  if (!connected.value) return;
  const shouldPoll = importing.value
    || fallbackRunning.value
    || Boolean(pendingAutoFallbackTaskId.value)
    || tasks.value.some((task) => ACTIVE_STATUSES.has(task.status));
  if (!shouldPoll) return;
  await loadTasks();
  if (taskDetail.value) {
    const current = tasks.value.find((task) => task.id === taskDetail.value?.id);
    if (current) {
      taskDetail.value = current;
      await loadTaskItems(current.id);
    }
  }
  const pendingId = pendingAutoFallbackTaskId.value;
  if (pendingId && !fallbackRunning.value) {
    const task = tasks.value.find((item) => item.id === pendingId);
    if (task && !ACTIVE_STATUSES.has(task.status)) {
      pendingAutoFallbackTaskId.value = null;
      if (task.failed > 0) {
        void startBrowserFallback(task, true);
      }
    }
  }
}

onMounted(async () => {
  await loadAll();
  await readBookmarks();
  pollTimer = window.setInterval(() => {
    void pollTasks();
  }, 3000);
});

onUnmounted(() => {
  if (noticeTimer) window.clearTimeout(noticeTimer);
  if (pollTimer) window.clearInterval(pollTimer);
});
</script>

<template>
  <div class="page">
    <header class="hero">
      <div class="brand-block">
        <div class="logo">拾</div>
        <div>
          <h1>拾页 <span>插件设置</span></h1>
          <p>把收藏夹变成可对话的知识库 · v{{ version }}</p>
        </div>
      </div>
      <div class="hero-status">
        <span class="status-dot" :class="{ on: connected }" />
        <span>{{ connected ? (me?.email || '已连接') : '未连接账号' }}</span>
      </div>
    </header>

    <div v-if="notice" class="notice" :class="noticeType">{{ notice }}</div>

    <main class="layout">
      <div class="column">
        <section class="card">
          <div class="card-head">
            <h2>账号连接</h2>
            <span v-if="connected" class="badge ok">已连接</span>
          </div>

          <template v-if="connected">
            <div class="account">
              <div class="avatar">{{ initial }}</div>
              <div class="account-main">
                <b>{{ me?.displayName || '拾页用户' }}</b>
                <span>{{ me?.email }}</span>
              </div>
              <button class="btn ghost small danger" @click="disconnect">断开</button>
            </div>
            <div v-if="quota" class="quota-grid">
              <div>
                <span>本月 Tokens</span>
                <b>{{ formatNumber(quota.tokensUsed) }} / {{ formatNumber(quota.tokenQuota) }}</b>
              </div>
              <div>
                <span>本月成本</span>
                <b>{{ formatCost(quota.costUsed) }} / {{ formatCost(quota.costQuota) }}</b>
              </div>
            </div>
            <p class="hint">插件令牌保存在此浏览器中。可以在网页端插件页重新生成授权码。</p>
          </template>

          <template v-else>
            <p class="card-intro">在网页端生成一次性授权码，然后粘贴到这里完成连接。</p>
            <ol class="steps">
              <li>打开 <a href="#" @click.prevent="openPluginPage">拾页网页端 · 插件</a>，登录后点击「生成授权码」。</li>
              <li>把 5 分钟内有效的授权码粘贴到下方。</li>
            </ol>
            <div class="inline-form">
              <input
                v-model="authCode"
                class="input"
                placeholder="粘贴授权码"
                @keydown.enter="connect"
              />
              <button
                class="btn primary"
                :disabled="connecting || !authCode.trim()"
                @click="connect"
              >{{ connecting ? '连接中…' : '连接账号' }}</button>
            </div>
          </template>

          <details class="advanced">
            <summary>高级：API 地址</summary>
            <div class="inline-form">
              <input v-model="apiBaseInput" class="input" />
              <button class="btn" @click="saveApiBase(true)">保存并测试</button>
              <button class="btn ghost" @click="resetApiBase">恢复默认</button>
            </div>
            <p class="hint">默认 {{ DEFAULT_API }}</p>
          </details>
        </section>

        <section class="card">
          <div class="card-head">
            <h2>插件偏好</h2>
            <button
              class="btn primary small"
              :disabled="savingPrefs || !connected"
              @click="savePreferences"
            >{{ savingPrefs ? '保存中…' : '保存偏好' }}</button>
          </div>
          <p v-if="!connected" class="hint">连接账号后可以保存服务端偏好。</p>

          <div class="field switch-row">
            <div>
              <label>显示悬浮球</label>
              <p>关闭后网页右下角不再显示拾页入口，快捷键仍可使用。</p>
            </div>
            <input v-model="pref.ballEnabled" type="checkbox" />
          </div>

          <div class="field">
            <label>默认问答模式</label>
            <select v-model="pref.defaultMode" class="input">
              <option value="LIBRARY">资料库</option>
              <option value="CURRENT">当前页</option>
              <option value="GENERAL">通用问答</option>
            </select>
          </div>

          <div class="field">
            <label>默认资料库范围</label>
            <select v-model="pref.defaultScope" class="input" @change="onPrefScopeChange">
              <option value="ALL">全部资料</option>
              <option value="FOLDER">按文件夹</option>
              <option value="TAG">按标签</option>
            </select>
          </div>

          <div v-if="pref.defaultScope === 'FOLDER'" class="field">
            <label>默认文件夹</label>
            <select v-model="pref.defaultScopeId" class="input">
              <option :value="null" disabled>请选择文件夹</option>
              <option v-for="folder in serverFolders" :key="folder.id" :value="folder.id">
                {{ folder.folderPath }}
              </option>
            </select>
            <p v-if="!serverFolders.length" class="hint">还没有服务端文件夹，先在右侧导入书签。</p>
          </div>

          <div v-if="pref.defaultScope === 'TAG'" class="field">
            <label>默认标签</label>
            <select v-model="pref.defaultScopeId" class="input">
              <option :value="null" disabled>请选择标签</option>
              <option v-for="tag in tags" :key="tag.id" :value="tag.id">{{ tag.name }}</option>
            </select>
            <p v-if="!tags.length" class="hint">还没有标签，资料生成标签后会出现在这里。</p>
          </div>

          <div class="field">
            <label>打开面板快捷键</label>
            <input
              v-model="shortcutInput"
              class="input"
              maxlength="64"
              placeholder="例如 alt+s，留空则关闭快捷键"
            />
          </div>

          <div class="field">
            <label>不注入的域名</label>
            <textarea
              v-model="blacklistText"
              class="input textarea"
              rows="4"
              placeholder="每行一个域名，例如 mail.google.com"
            />
            <p class="hint">这些网站上不会显示悬浮球和快捷键。</p>
          </div>
        </section>
      </div>

      <div class="column wide">
        <section class="card">
          <div class="card-head">
            <h2>书签导入</h2>
            <button class="btn" :disabled="readingBookmarks" @click="readBookmarks">
              {{ readingBookmarks ? '读取中…' : '读取浏览器书签' }}
            </button>
          </div>
          <p class="card-intro">
            选择一个书签文件夹，拾页会抓取正文、切片并建立索引。单批 50 条，自动分批提交。
          </p>

          <div v-if="browserFolders.length" class="import-layout">
            <div class="folder-list">
              <button
                v-for="folder in browserFolders"
                :key="folder.id"
                type="button"
                class="folder-row"
                :class="{ active: selectedFolderId === folder.id }"
                :style="{ paddingLeft: `${10 + Math.min(folder.depth, 8) * 14}px` }"
                @click="selectFolder(folder)"
              >
                <span class="folder-icon">{{ folder.depth === 0 ? '⌂' : '▸' }}</span>
                <span class="folder-name">{{ folder.title }}</span>
                <span class="folder-count">{{ folder.count }}</span>
              </button>
            </div>

            <div class="import-side">
              <p class="selected-path">{{ selectedFolder?.path || '尚未选择文件夹' }}</p>
              <label class="check-row">
                <input v-model="recursive" type="checkbox" @change="onRecursiveChange" />
                包含子文件夹
              </label>
              <label class="check-row">
                <input v-model="autoSyncEnabled" type="checkbox" @change="persistAutoSync" />
                新增书签自动同步
              </label>
              <label class="check-row">
                <input
                  v-model="browserFallbackAuto"
                  type="checkbox"
                  @change="onAutoFallbackChange"
                />
                失败后自动用浏览器兜底
              </label>
              <p class="hint">需要保持此设置页打开；会依次在后台打开失败页面。</p>
              <p class="hint">{{ previewHint }}</p>
              <button class="btn primary" :disabled="!canImport" @click="startImport">
                {{ importing
                  ? '提交中…'
                  : selectedFolderPausedTask
                    ? '任务已暂停'
                    : selectedFolderRunningTask
                      ? '当前任务进行中…'
                      : '开始导入' }}
              </button>
              <div v-if="importing" class="progress">
                <div class="progress-bar"><i :style="{ width: progressPercent }" /></div>
                <span>{{ importMessage || `${importProgress.done} / ${importProgress.total}` }}</span>
              </div>
              <div v-if="displayTask" class="task-progress">
                <div class="task-progress-head">
                  <b>{{ statusLabel(displayTask.status) }}</b>
                  <span>{{ taskDone }} / {{ displayTask.total }} · {{ taskPercent }}</span>
                </div>
                <div class="progress-bar"><i :style="{ width: taskPercent }" /></div>
                <p class="hint">
                  成功 {{ displayTask.success }} · 失败 {{ displayTask.failed }} · 跳过 {{ displayTask.skipped }}
                </p>
                <p v-if="displayTask.failed" class="hint task-failure-hint">
                  登录页、控制台、纯前端应用（SPA）和内网地址通常无法抓取正文；点下方「查看条目」可看具体原因。
                </p>
              </div>
              <p v-if="importResult" class="import-result">{{ importResult }}</p>
            </div>
          </div>
          <p v-else class="empty">还没有读取书签。点击右上角「读取浏览器书签」。</p>
        </section>

        <section class="card">
          <div class="card-head">
            <h2>最近导入</h2>
            <div class="task-head-actions">
              <button class="btn ghost small" @click="showAllTasks = !showAllTasks">
                {{ showAllTasks ? '只看最新' : `全部任务 (${tasks.length})` }}
              </button>
              <button
                v-if="tasks.length"
                class="btn ghost small danger"
                @click="cleanupHistoryTasks"
              >清理历史</button>
              <button class="btn ghost small" :disabled="!connected" @click="loadTasks">刷新</button>
            </div>
          </div>
          <p v-if="!connected" class="empty">连接账号后显示导入任务。</p>
          <p v-else-if="!visibleTasks.length" class="empty">还没有导入任务。</p>
          <div v-else class="task-list">
            <div v-for="task in visibleTasks" :key="task.id" class="task-row">
              <div class="task-main">
                <div class="task-title">
                  <b>#{{ task.id }}</b>
                  <span class="task-path">{{ task.folderPath }}</span>
                  <span class="badge" :class="statusTone(task.status)">
                    {{ statusLabel(task.status) }}
                  </span>
                </div>
                <div class="task-meta">
                  总数 {{ task.total }} · 成功 {{ task.success }} · 失败 {{ task.failed }} ·
                  跳过 {{ task.skipped }} · {{ formatDate(task.createdAt) }}
                </div>
                <div class="task-actions">
                  <button class="btn ghost small" @click="toggleTask(task)">
                    {{ taskDetail?.id === task.id ? '收起条目' : '查看条目' }}
                  </button>
                  <button
                    v-if="task.status === 'PAUSED'"
                    class="btn ghost small"
                    @click="resumeTask(task)"
                  >恢复</button>
                  <button
                    v-if="canCancel(task)"
                    class="btn ghost small danger"
                    @click="cancelTask(task)"
                  >取消</button>
                  <button
                    v-if="canRetry(task)"
                    class="btn ghost small"
                    @click="retryTask(task)"
                  >重试失败项</button>
                  <button
                    v-if="canBrowserFallback(task)"
                    class="btn ghost small"
                    @click="startBrowserFallback(task)"
                  >浏览器兜底</button>
                  <button
                    v-if="canDeleteTask(task)"
                    class="btn ghost small danger"
                    @click="deleteTask(task)"
                  >删除记录</button>
                </div>
              </div>
              <div
                v-if="fallbackTaskId === task.id && (fallbackRunning || fallbackResult)"
                class="fallback-box"
              >
                <div class="task-progress-head">
                  <b>{{ fallbackRunning ? '浏览器兜底中' : '浏览器兜底结果' }}</b>
                  <span v-if="fallbackProgress.total">
                    {{ fallbackProgress.done }} / {{ fallbackProgress.total }} · {{ fallbackPercent }}
                  </span>
                </div>
                <div v-if="fallbackProgress.total" class="progress-bar">
                  <i :style="{ width: fallbackPercent }" />
                </div>
                <p class="hint">{{ fallbackRunning ? fallbackMessage : fallbackResult }}</p>
                <button
                  v-if="fallbackRunning"
                  class="btn ghost small danger"
                  @click="cancelBrowserFallback"
                >停止</button>
              </div>
              <div v-if="taskDetail?.id === task.id" class="task-items">
                <p v-if="taskItemsLoading" class="hint">加载条目…</p>
                <p v-else-if="!taskItems.length" class="hint">暂无条目。</p>
                <div v-for="item in taskItems" :key="item.id" class="item-row">
                  <span class="badge" :class="statusTone(item.status)">
                    {{ statusLabel(item.status) }}
                  </span>
                  <a
                    v-if="/^https?:/i.test(item.url)"
                    :href="item.url"
                    target="_blank"
                    rel="noopener noreferrer"
                    :title="item.url"
                  >{{ item.title || item.url }}</a>
                  <span v-else>{{ item.title || item.url }}</span>
                  <span v-if="item.errorMessage" class="item-error">
                    {{ item.errorCode || 'ERROR' }}：{{ item.errorMessage }}
                  </span>
                </div>
              </div>
            </div>
          </div>
        </section>
      </div>
    </main>

    <footer class="footer">
      拾页 ShiYe · 数据保存在你的资料库，插件不收集浏览记录。
    </footer>
  </div>
</template>
