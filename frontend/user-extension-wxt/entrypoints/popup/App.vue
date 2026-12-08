<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { browser } from 'wxt/browser';
import {
  getHealth,
  getMe,
  getPluginSettings,
  getQuota,
  updatePluginSettings,
} from '../../src/lib/api';
import { ApiError } from '../../src/lib/api-error';
import {
  getSettings,
  updateSettings,
  webBase,
  type ExtensionSettings,
} from '../../src/lib/storage';
import type { PluginSettings, Quota, UserSummary } from '../../src/lib/types';

const version = browser.runtime.getManifest().version;
const settings = ref<ExtensionSettings | null>(null);
const me = ref<UserSummary | null>(null);
const quota = ref<Quota | null>(null);
const pluginSettings = ref<PluginSettings | null>(null);
const ballEnabled = ref(true);
const busy = ref(false);
const notice = ref('');
const noticeType = ref<'ok' | 'error'>('ok');

const connected = computed(() => Boolean(settings.value?.shiyeAccessToken));

function flash(text: string, type: 'ok' | 'error' = 'ok') {
  notice.value = text;
  noticeType.value = type;
}

function errorText(ex: unknown): string {
  if (ex instanceof ApiError) return ex.message;
  if (ex instanceof Error) return ex.message;
  return '操作失败，请稍后重试。';
}

function formatNumber(value: number): string {
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(1)}m`;
  if (value >= 1_000) return `${(value / 1_000).toFixed(1)}k`;
  return String(value);
}

onMounted(async () => {
  settings.value = await getSettings();
  ballEnabled.value = settings.value.ballEnabled;
  if (!settings.value.shiyeAccessToken) return;
  const results = await Promise.allSettled([getMe(), getQuota(), getPluginSettings()]);
  const [meResult, quotaResult, pluginResult] = results;
  if (meResult.status === 'fulfilled') me.value = meResult.value;
  if (quotaResult.status === 'fulfilled') quota.value = quotaResult.value;
  if (pluginResult.status === 'fulfilled') {
    pluginSettings.value = pluginResult.value;
    ballEnabled.value = pluginResult.value.ballEnabled;
  }
  settings.value = await getSettings();
});

async function onBallChange() {
  if (busy.value) return;
  const next = ballEnabled.value;
  await updateSettings({ ballEnabled: next });
  if (!connected.value) return;
  busy.value = true;
  try {
    const base = pluginSettings.value || (await getPluginSettings());
    const updated = await updatePluginSettings({ ...base, ballEnabled: next });
    pluginSettings.value = updated;
    ballEnabled.value = updated.ballEnabled;
    flash(updated.ballEnabled ? '已显示悬浮球' : '已隐藏悬浮球');
  } catch (ex) {
    ballEnabled.value = !next;
    await updateSettings({ ballEnabled: !next });
    flash(errorText(ex), 'error');
  } finally {
    busy.value = false;
  }
}

async function openPanel() {
  try {
    const tabs = await browser.tabs.query({ active: true, currentWindow: true });
    const tabId = tabs[0]?.id;
    if (!tabId) {
      flash('没有找到当前标签页', 'error');
      return;
    }
    await browser.tabs.sendMessage(tabId, { type: 'TOGGLE_PANEL' });
    window.close();
  } catch {
    flash('当前页面不支持拾页面板，请刷新页面后再试', 'error');
  }
}

function openOptions() {
  void browser.runtime.openOptionsPage();
  window.close();
}

function openPluginPage() {
  const base = settings.value?.apiBaseUrl;
  if (!base) return;
  void browser.tabs.create({ url: `${webBase(base)}/plugin` });
  window.close();
}

async function checkBackend() {
  busy.value = true;
  const ok = await getHealth();
  flash(ok ? '后端连接正常' : '后端没有响应', ok ? 'ok' : 'error');
  busy.value = false;
}
</script>

<template>
  <div class="popup">
    <header class="head">
      <div class="brand">
        <span class="logo">拾</span>
        <div>
          <b>拾页</b>
          <span class="version">v{{ version }}</span>
        </div>
      </div>
      <span class="dot" :class="{ on: connected }" :title="connected ? '已连接' : '未连接'" />
    </header>

    <div class="user-line">
      <template v-if="connected">
        <b>{{ me?.displayName || '拾页用户' }}</b>
        <span>{{ me?.email }}</span>
      </template>
      <template v-else>
        <b>未连接账号</b>
        <span>在设置页填入授权码后开始使用</span>
      </template>
    </div>

    <div v-if="quota" class="quota">
      <div>
        <span>本月 Tokens</span
        ><b>{{ formatNumber(quota.tokensUsed) }} / {{ formatNumber(quota.tokenQuota) }}</b>
      </div>
      <div>
        <span>本月成本</span><b>¥{{ Number(quota.costUsed || 0).toFixed(4) }}</b>
      </div>
    </div>

    <label class="switch-row">
      <span>
        <b>网页悬浮球</b>
        <small>{{ connected ? '同步到账号偏好' : '仅保存在此浏览器' }}</small>
      </span>
      <input v-model="ballEnabled" type="checkbox" :disabled="busy" @change="onBallChange" />
    </label>

    <div class="actions">
      <button class="btn primary" @click="openPanel">在当前页打开面板</button>
      <button class="btn" @click="openOptions">插件设置</button>
      <button v-if="connected" class="btn ghost" @click="openPluginPage">网页端插件页</button>
      <button class="btn ghost" :disabled="busy" @click="checkBackend">检查后端</button>
    </div>

    <p v-if="notice" class="notice" :class="noticeType">{{ notice }}</p>

    <footer class="foot">把收藏夹变成可对话的知识库</footer>
  </div>
</template>
