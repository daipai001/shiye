import { computed, ref, toRaw, type Ref } from 'vue';
import { browser } from 'wxt/browser';
import {
  connectWithCode,
  getFolders,
  getHealth,
  getMe,
  getPluginSettings,
  getQuota,
  getTags,
} from '../../src/lib/api';
import {
  clearAuth,
  DEFAULT_API,
  getSettings,
  updateSettings,
  webBase,
  type ExtensionSettings,
} from '../../src/lib/storage';
import type {
  BookmarkFolder,
  PluginSettings,
  Quota,
  TagOption,
  UserSummary,
} from '../../src/lib/types';

const BUILTIN_ORIGINS = new Set([
  'https://shiye.myhyw.asia/*',
  'http://localhost:18080/*',
  'http://127.0.0.1:18080/*',
]);

export interface AccountOptions {
  serverFolders: Ref<BookmarkFolder[]>;
  tags: Ref<TagOption[]>;
  applyPluginSettings: (plugin: PluginSettings) => void;
  onLocalSettings: (settings: ExtensionSettings) => void;
  onDisconnected: () => void;
  loadTasks: () => Promise<void>;
  readBookmarks: () => Promise<void>;
  confirm: (message: string, title: string) => Promise<boolean>;
  flash: (text: string, type?: 'ok' | 'error') => void;
  errorText: (ex: unknown) => string;
}

export function useAccount(options: AccountOptions) {
  const settings = ref<ExtensionSettings | null>(null);
  const me = ref<UserSummary | null>(null);
  const quota = ref<Quota | null>(null);
  const connected = computed(() => Boolean(settings.value?.shiyeAccessToken));
  const authCode = ref('');
  const connecting = ref(false);
  const apiBaseInput = ref(DEFAULT_API);
  const initial = computed(() => {
    const text = me.value?.displayName || me.value?.email || '拾';
    return text.slice(0, 1).toUpperCase();
  });

  async function loadLocal() {
    settings.value = await getSettings();
    apiBaseInput.value = settings.value.apiBaseUrl;
    options.onLocalSettings(settings.value);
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
        options.flash(options.errorText(ex), 'error');
        return;
      }
    }
    await refreshServerData();
    await options.loadTasks();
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
      options.applyPluginSettings(pluginResult.value);
    }
    if (quotaResult.status === 'fulfilled') {
      quota.value = quotaResult.value;
    }
    if (folderResult.status === 'fulfilled') {
      options.serverFolders.value = folderResult.value;
    }
    if (tagResult.status === 'fulfilled') {
      options.tags.value = tagResult.value;
    }
    settings.value = await getSettings();
    if (!settings.value.shiyeAccessToken) {
      me.value = null;
    }
  }

  async function saveApiBase(notify = true): Promise<boolean> {
    const base = apiBaseInput.value.trim().replace(/\/+$/, '');
    let origin: string;
    try {
      const url = new URL(base);
      if (!/^https?:$/.test(url.protocol)) throw new Error('bad protocol');
      origin = `${url.protocol}//${url.host}/*`;
    } catch {
      options.flash('API 地址必须是有效的 http/https URL', 'error');
      return false;
    }
    if (!BUILTIN_ORIGINS.has(origin)) {
      try {
        const granted = await browser.permissions.request({ origins: [origin] });
        if (!granted) {
          options.flash('需要授权访问该 API 域名才能保存', 'error');
          return false;
        }
      } catch {
        options.flash('当前浏览器不支持授权这个 API 域名', 'error');
        return false;
      }
    }
    await updateSettings({ apiBaseUrl: base });
    await loadLocal();
    apiBaseInput.value = base;
    if (notify) {
      const ok = await getHealth();
      options.flash(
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
      options.flash(`连接成功，欢迎回来，${token.user.displayName || token.user.email}`, 'ok');
      await loadAll();
      await options.readBookmarks();
    } catch (ex) {
      options.flash(options.errorText(ex), 'error');
    } finally {
      connecting.value = false;
    }
  }

  async function disconnect() {
    if (!(await options.confirm('确定断开当前账号？本地令牌会被清除。', '断开账号'))) return;
    await clearAuth();
    me.value = null;
    quota.value = null;
    options.onDisconnected();
    await loadLocal();
    options.flash('已断开账号', 'ok');
  }

  function openPluginPage() {
    const base = settings.value?.apiBaseUrl || DEFAULT_API;
    void browser.tabs.create({ url: `${webBase(base)}/plugin` });
  }

  return {
    settings,
    me,
    quota,
    connected,
    authCode,
    connecting,
    apiBaseInput,
    initial,
    loadLocal,
    loadAll,
    refreshServerData,
    saveApiBase,
    resetApiBase,
    connect,
    disconnect,
    openPluginPage,
  };
}
