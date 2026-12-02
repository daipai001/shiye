<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { browser } from 'wxt/browser';
import {
  ApiError,
  cancelChat,
  collectPage,
  deleteConversation,
  getArticle,
  getConversations,
  getFolders,
  getMessages,
  getPluginSettings,
  getQuota,
  getTags,
  getTeamTaxonomy,
  getTeams,
  renameConversation,
  sendFeedback,
  streamChat,
} from '../../src/lib/api';
import { extractPageContent, pageTitle } from '../../src/lib/page';
import {
  getSettings,
  isConnected,
  updateSettings,
  webBase,
  type ExtensionSettings,
} from '../../src/lib/storage';
import type {
  ChatMessage,
  ChatScope,
  ChatScopeType,
  Citation,
  Conversation,
  PluginSettings,
  Quota,
} from '../../src/lib/types';

type Mode = 'library' | 'page' | 'general';
type Tab = 'chat' | 'save';

const BALL_SIZE = 54;
const VIEWPORT_MARGIN = 8;
const DEFAULT_BALL_MARGIN = 24;
const DEFAULT_PANEL_WIDTH = 480;
const DEFAULT_PANEL_HEIGHT = 640;
const MIN_PANEL_WIDTH = 360;
const MIN_PANEL_HEIGHT = 420;

interface ScopeOption {
  key: string;
  label: string;
  type: ChatScopeType;
  id?: string | null;
}

interface UiMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  citations: Citation[];
  feedback?: 'UP' | 'DOWN' | null;
  status?: string;
  pending?: boolean;
}

const settings = ref<ExtensionSettings | null>(null);
const serverSettings = ref<PluginSettings | null>(null);
const connected = computed(() => Boolean(settings.value && isConnected(settings.value)));
const panelOpen = ref(false);
const tab = ref<Tab>('chat');
const mode = ref<Mode>('library');
const scopeKey = ref('all');
const scopeOptions = ref<ScopeOption[]>([{ key: 'all', label: '全部资料', type: 'ALL' }]);
const conversations = ref<Conversation[]>([]);
const conversationTotal = ref(0);
const conversationPage = ref(1);
const historyOpen = ref(false);
const historyLoading = ref(false);
const historyLoadingMore = ref(false);
const conversationId = ref<string | null>(null);
const messages = ref<UiMessage[]>([]);
const streaming = ref(false);
const error = ref('');
const quota = ref<Quota | null>(null);
const lastQuestion = ref('');
const requestId = ref<string | null>(null);
const abortController = ref<AbortController | null>(null);
const questionInput = ref('');
const saveTitle = ref('');
const saveMeta = ref('');
const saveResult = ref('');
const saveState = ref<'idle' | 'saving' | 'ok' | 'error'>('idle');
const messagesEl = ref<HTMLElement | null>(null);
const initialized = ref(false);
const viewportWidth = ref(window.innerWidth);
const viewportHeight = ref(window.innerHeight);
const ballX = ref(window.innerWidth - DEFAULT_BALL_MARGIN - BALL_SIZE);
const ballY = ref(window.innerHeight - DEFAULT_BALL_MARGIN - BALL_SIZE);
const panelLeft = ref(0);
const panelTop = ref(0);
const panelWidth = ref(DEFAULT_PANEL_WIDTH);
const panelHeight = ref(DEFAULT_PANEL_HEIGHT);
const panelManualPosition = ref<{ x: number; y: number } | null>(null);
const resizing = ref(false);
const panelDragging = ref(false);
const ballPositionReady = ref(false);

const visible = computed(() => {
  if (panelOpen.value) return true;
  if (!settings.value?.ballEnabled) return false;
  if (serverSettings.value && !serverSettings.value.ballEnabled) return false;
  return !isBlacklisted(serverSettings.value);
});

const currentScope = computed<ScopeOption>(() => {
  return scopeOptions.value.find((item) => item.key === scopeKey.value)
    || { key: 'all', label: '全部资料', type: 'ALL' };
});

const quotaText = computed(() => {
  if (!quota.value) return '';
  return `${formatNumber(quota.value.tokensUsed)} / ${formatNumber(quota.value.tokenQuota)} tokens`;
});

const quotaTitle = computed(() => {
  if (!quota.value) return '';
  return `本月成本 ¥${Number(quota.value.costUsed || 0).toFixed(4)} / ¥${Number(quota.value.costQuota || 0).toFixed(4)}`;
});

const placeholder = computed(() => {
  if (mode.value === 'page') return '问当前页面的内容…';
  if (mode.value === 'general') return '直接问模型，不检索资料库…';
  return '问我收藏的资料…';
});

const modeHint = computed(() => {
  if (mode.value === 'page') return '回答只基于当前页面，不会写入资料库。';
  if (mode.value === 'general') return '通用问答不检索资料库，回答不带引用。';
  return '回答基于你的资料库，并附原文引用。';
});

const ballStyle = computed(() => ({
  left: `${ballX.value}px`,
  top: `${ballY.value}px`,
}));

const renderPanelWidth = computed(() => {
  return Math.min(panelWidth.value, Math.max(260, viewportWidth.value - VIEWPORT_MARGIN * 2));
});

const renderPanelHeight = computed(() => {
  return Math.min(panelHeight.value, Math.max(300, viewportHeight.value - VIEWPORT_MARGIN * 2));
});

const panelStyle = computed(() => ({
  width: `${renderPanelWidth.value}px`,
  height: `${renderPanelHeight.value}px`,
  left: `${panelLeft.value}px`,
  top: `${panelTop.value}px`,
}));

function defaultPanelPosition(): { left: number; top: number } {
  const width = renderPanelWidth.value;
  const height = renderPanelHeight.value;
  const margin = VIEWPORT_MARGIN;
  const gap = 20;
  const spaceAbove = ballY.value - margin;
  const spaceBelow = viewportHeight.value - (ballY.value + BALL_SIZE) - margin;
  const spaceLeft = ballX.value - margin;
  const spaceRight = viewportWidth.value - (ballX.value + BALL_SIZE) - margin;
  const maxLeft = Math.max(margin, viewportWidth.value - width - margin);
  const maxTop = Math.max(margin, viewportHeight.value - height - margin);

  if (spaceAbove >= height + gap) {
    return {
      left: clamp(ballX.value + BALL_SIZE - width, margin, maxLeft),
      top: ballY.value - height - gap,
    };
  }
  if (spaceBelow >= height + gap) {
    return {
      left: clamp(ballX.value + BALL_SIZE - width, margin, maxLeft),
      top: ballY.value + BALL_SIZE + gap,
    };
  }
  if (spaceLeft >= width + gap) {
    return {
      left: ballX.value - width - gap,
      top: clamp(ballY.value + BALL_SIZE / 2 - height / 2, margin, maxTop),
    };
  }
  if (spaceRight >= width + gap) {
    return {
      left: ballX.value + BALL_SIZE + gap,
      top: clamp(ballY.value + BALL_SIZE / 2 - height / 2, margin, maxTop),
    };
  }
  return {
    left: clamp(ballX.value + BALL_SIZE - width, margin, maxLeft),
    top: clamp(ballY.value + BALL_SIZE / 2 - height / 2, margin, maxTop),
  };
}

function positionPanel() {
  const width = renderPanelWidth.value;
  const height = renderPanelHeight.value;
  const margin = VIEWPORT_MARGIN;
  const maxLeft = Math.max(margin, viewportWidth.value - width - margin);
  const maxTop = Math.max(margin, viewportHeight.value - height - margin);
  const manual = panelManualPosition.value;
  const base = manual
    ? { left: manual.x, top: manual.y }
    : defaultPanelPosition();
  panelLeft.value = clamp(base.left, margin, maxLeft);
  panelTop.value = clamp(base.top, margin, maxTop);
  if (manual) {
    panelManualPosition.value = {
      x: panelLeft.value,
      y: panelTop.value,
    };
  }
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), Math.max(min, max));
}

function clampBallPosition() {
  ballX.value = clamp(
    ballX.value,
    VIEWPORT_MARGIN,
    Math.max(VIEWPORT_MARGIN, viewportWidth.value - BALL_SIZE - VIEWPORT_MARGIN),
  );
  ballY.value = clamp(
    ballY.value,
    VIEWPORT_MARGIN,
    Math.max(VIEWPORT_MARGIN, viewportHeight.value - BALL_SIZE - VIEWPORT_MARGIN),
  );
}

function defaultBallPosition() {
  ballX.value = Math.max(VIEWPORT_MARGIN, viewportWidth.value - DEFAULT_BALL_MARGIN - BALL_SIZE);
  ballY.value = Math.max(VIEWPORT_MARGIN, viewportHeight.value - DEFAULT_BALL_MARGIN - BALL_SIZE);
}

function applyUiPrefs(next: ExtensionSettings) {
  if (next.ballPosition) {
    ballX.value = next.ballPosition.x;
    ballY.value = next.ballPosition.y;
    ballPositionReady.value = true;
    clampBallPosition();
  } else if (!ballPositionReady.value) {
    defaultBallPosition();
    ballPositionReady.value = true;
  }
  panelManualPosition.value = next.panelPosition
    ? { x: next.panelPosition.x, y: next.panelPosition.y }
    : null;
  if (Number.isFinite(next.panelWidth)) {
    panelWidth.value = clamp(next.panelWidth, MIN_PANEL_WIDTH, viewportWidth.value - VIEWPORT_MARGIN * 2);
  }
  if (Number.isFinite(next.panelHeight)) {
    panelHeight.value = clamp(next.panelHeight, MIN_PANEL_HEIGHT, viewportHeight.value - VIEWPORT_MARGIN * 2);
  }
  if (panelOpen.value) positionPanel();
}

async function persistUiPrefs() {
  await updateSettings({
    ballPosition: {
      x: Math.round(ballX.value),
      y: Math.round(ballY.value),
    },
    panelPosition: panelManualPosition.value
      ? {
          x: Math.round(panelManualPosition.value.x),
          y: Math.round(panelManualPosition.value.y),
        }
      : null,
    panelWidth: Math.round(panelWidth.value),
    panelHeight: Math.round(panelHeight.value),
  });
}

function onWindowResize() {
  viewportWidth.value = window.innerWidth;
  viewportHeight.value = window.innerHeight;
  clampBallPosition();
  panelWidth.value = clamp(
    panelWidth.value,
    MIN_PANEL_WIDTH,
    Math.max(260, viewportWidth.value - VIEWPORT_MARGIN * 2),
  );
  panelHeight.value = clamp(
    panelHeight.value,
    MIN_PANEL_HEIGHT,
    Math.max(300, viewportHeight.value - VIEWPORT_MARGIN * 2),
  );
  if (panelOpen.value) positionPanel();
}

let ballDrag: {
  startX: number;
  startY: number;
  originX: number;
  originY: number;
  moved: boolean;
} | null = null;
let suppressBallClickUntil = 0;

function onBallPointerDown(event: PointerEvent) {
  if (event.button !== 0) return;
  ballDrag = {
    startX: event.clientX,
    startY: event.clientY,
    originX: ballX.value,
    originY: ballY.value,
    moved: false,
  };
  (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
}

function onBallPointerMove(event: PointerEvent) {
  if (!ballDrag) return;
  const dx = event.clientX - ballDrag.startX;
  const dy = event.clientY - ballDrag.startY;
  if (!ballDrag.moved && Math.hypot(dx, dy) < 4) return;
  ballDrag.moved = true;
  ballX.value = clamp(
    ballDrag.originX + dx,
    VIEWPORT_MARGIN,
    Math.max(VIEWPORT_MARGIN, viewportWidth.value - BALL_SIZE - VIEWPORT_MARGIN),
  );
  ballY.value = clamp(
    ballDrag.originY + dy,
    VIEWPORT_MARGIN,
    Math.max(VIEWPORT_MARGIN, viewportHeight.value - BALL_SIZE - VIEWPORT_MARGIN),
  );
  if (panelOpen.value) positionPanel();
}

function onBallPointerUp(event: PointerEvent) {
  if (!ballDrag) return;
  const moved = ballDrag.moved;
  ballDrag = null;
  try {
    (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  } catch {
    // 指针已释放
  }
  if (moved) {
    suppressBallClickUntil = Date.now() + 250;
    void persistUiPrefs();
  }
}

function onBallClick() {
  if (Date.now() < suppressBallClickUntil) return;
  void togglePanel();
}

let panelDrag: {
  startX: number;
  startY: number;
  left: number;
  top: number;
  moved: boolean;
} | null = null;

function startPanelDrag(event: PointerEvent) {
  if (event.button !== 0 || resizing.value) return;
  const target = event.target as HTMLElement | null;
  if (target?.closest('button, a, input, select, textarea')) return;
  event.preventDefault();
  panelDragging.value = true;
  panelDrag = {
    startX: event.clientX,
    startY: event.clientY,
    left: panelLeft.value,
    top: panelTop.value,
    moved: false,
  };
  (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
}

function onPanelDragMove(event: PointerEvent) {
  if (!panelDrag) return;
  const dx = event.clientX - panelDrag.startX;
  const dy = event.clientY - panelDrag.startY;
  if (!panelDrag.moved && Math.hypot(dx, dy) < 3) return;
  panelDrag.moved = true;
  const margin = VIEWPORT_MARGIN;
  const width = renderPanelWidth.value;
  const height = renderPanelHeight.value;
  const left = clamp(
    panelDrag.left + dx,
    margin,
    Math.max(margin, viewportWidth.value - width - margin),
  );
  const top = clamp(
    panelDrag.top + dy,
    margin,
    Math.max(margin, viewportHeight.value - height - margin),
  );
  panelLeft.value = left;
  panelTop.value = top;
  panelManualPosition.value = { x: left, y: top };
}

function endPanelDrag(event: PointerEvent) {
  if (!panelDrag) return;
  const moved = panelDrag.moved;
  panelDrag = null;
  panelDragging.value = false;
  try {
    (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  } catch {
    // 指针已释放
  }
  if (moved) void persistUiPrefs();
}

function resetPanelPosition() {
  panelManualPosition.value = null;
  if (panelOpen.value) positionPanel();
  void persistUiPrefs();
}

type ResizeCorner = 'nw' | 'ne' | 'sw' | 'se';

let resizeDrag: {
  startX: number;
  startY: number;
  width: number;
  height: number;
  left: number;
  top: number;
  corner: ResizeCorner;
} | null = null;

function startResize(event: PointerEvent, corner: ResizeCorner) {
  if (event.button !== 0) return;
  event.preventDefault();
  event.stopPropagation();
  resizing.value = true;
  resizeDrag = {
    startX: event.clientX,
    startY: event.clientY,
    width: renderPanelWidth.value,
    height: renderPanelHeight.value,
    left: panelLeft.value,
    top: panelTop.value,
    corner,
  };
  (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
}

function onResizeMove(event: PointerEvent) {
  if (!resizeDrag) return;
  const margin = VIEWPORT_MARGIN;
  const dx = event.clientX - resizeDrag.startX;
  const dy = event.clientY - resizeDrag.startY;
  const minWidth = Math.min(MIN_PANEL_WIDTH, viewportWidth.value - margin * 2);
  const minHeight = Math.min(MIN_PANEL_HEIGHT, viewportHeight.value - margin * 2);
  const ballRight = ballX.value + BALL_SIZE;
  const ballBottom = ballY.value + BALL_SIZE;
  const startRight = resizeDrag.left + resizeDrag.width;
  const startBottom = resizeDrag.top + resizeDrag.height;
  const gap = 12;
  let width = resizeDrag.width;
  let height = resizeDrag.height;
  let left = resizeDrag.left;
  let top = resizeDrag.top;

  let maxWidthEast = viewportWidth.value - margin - resizeDrag.left;
  if (startRight <= ballX.value + 2) {
    maxWidthEast = Math.min(maxWidthEast, ballX.value - gap - resizeDrag.left);
  }
  let maxWidthWest = startRight - margin;
  if (resizeDrag.left >= ballRight - 2) {
    maxWidthWest = Math.min(maxWidthWest, startRight - ballRight - gap);
  }
  let maxHeightSouth = viewportHeight.value - margin - resizeDrag.top;
  if (startBottom <= ballY.value + 2) {
    maxHeightSouth = Math.min(maxHeightSouth, ballY.value - gap - resizeDrag.top);
  }
  let maxHeightNorth = startBottom - margin;
  if (resizeDrag.top >= ballBottom - 2) {
    maxHeightNorth = Math.min(maxHeightNorth, startBottom - ballBottom - gap);
  }

  if (resizeDrag.corner.includes('e')) {
    width = clamp(resizeDrag.width + dx, minWidth, Math.max(minWidth, maxWidthEast));
  }
  if (resizeDrag.corner.includes('w')) {
    width = clamp(resizeDrag.width - dx, minWidth, Math.max(minWidth, maxWidthWest));
    left = startRight - width;
  }
  if (resizeDrag.corner.includes('s')) {
    height = clamp(resizeDrag.height + dy, minHeight, Math.max(minHeight, maxHeightSouth));
  }
  if (resizeDrag.corner.includes('n')) {
    height = clamp(resizeDrag.height - dy, minHeight, Math.max(minHeight, maxHeightNorth));
    top = startBottom - height;
  }

  panelLeft.value = left;
  panelTop.value = top;
  panelWidth.value = width;
  panelHeight.value = height;
}

function endResize(event: PointerEvent) {
  if (!resizeDrag) return;
  resizeDrag = null;
  resizing.value = false;
  try {
    (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  } catch {
    // 指针已释放
  }
  void persistUiPrefs();
}

function formatNumber(value: number): string {
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(1)}m`;
  if (value >= 1_000) return `${(value / 1_000).toFixed(1)}k`;
  return String(value);
}

function formatTime(value?: string | null): string {
  if (!value) return '';
  const text = String(value);
  const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(text);
  const date = new Date(hasZone ? text : `${text}Z`);
  if (Number.isNaN(date.getTime())) return text.replace('T', ' ').slice(0, 16);
  return date.toLocaleString('zh-CN', { hour12: false });
}

function isBlacklisted(plugin: PluginSettings | null): boolean {
  if (!plugin || !Array.isArray(plugin.siteBlacklist)) return false;
  const host = location.hostname.toLowerCase();
  return plugin.siteBlacklist.some((entry) => {
    const value = String(entry || '').toLowerCase().trim();
    return Boolean(value) && (host === value || host.endsWith(`.${value}`));
  });
}

function scopeKeyFor(type: string, id?: string | null): string {
  if (type === 'FOLDER') return `folder:${id || ''}`;
  if (type === 'TAG') return `tag:${id || ''}`;
  if (type === 'ARTICLE') return `article:${id || ''}`;
  if (type === 'TEAM') return `team:${id || ''}`;
  if (type === 'TEAM_TAG') return `team-tag:${id || ''}`;
  if (type === 'TEAM_FOLDER') return `team-folder:${id || ''}`;
  return 'all';
}

function addScopeIfMissing(key: string, type: string, id?: string | null) {
  if (scopeOptions.value.some((item) => item.key === key)) return;
  const label = type === 'FOLDER' ? '当前会话文件夹'
    : type === 'TAG' ? '当前会话标签'
      : type === 'ARTICLE' ? '单篇资料'
        : type === 'TEAM' ? '当前会话团队'
          : type === 'TEAM_TAG' ? '当前会话团队标签'
            : type === 'TEAM_FOLDER' ? '当前会话团队文件夹'
              : '当前会话范围';
  scopeOptions.value.push({ key, label, type: type as ChatScopeType, id });
}

async function refreshSettings(): Promise<void> {
  settings.value = await getSettings();
  applyUiPrefs(settings.value);
}

async function initialize(force = false) {
  if (initialized.value && !force) return;
  initialized.value = true;
  await refreshSettings();
  historyOpen.value = false;
  conversationId.value = null;
  messages.value = [];
  error.value = '';
  lastQuestion.value = '';
  if (!connected.value) {
    serverSettings.value = null;
    conversations.value = [];
    conversationTotal.value = 0;
    conversationPage.value = 1;
    quota.value = null;
    scopeOptions.value = [{ key: 'all', label: '全部资料', type: 'ALL' }];
    return;
  }
  try {
    serverSettings.value = await getPluginSettings();
  } catch (ex) {
    serverSettings.value = null;
    await refreshSettings();
    if (!connected.value) return;
    error.value = errorMessage(ex);
  }
  if (serverSettings.value) {
    await updateSettings({ ballEnabled: serverSettings.value.ballEnabled });
    await refreshSettings();
  }
  await loadScopeOptions();
  applyDefaultMode();
  await Promise.all([loadQuota(), loadConversations()]);
}

function applyDefaultMode() {
  const defaultMode = serverSettings.value?.defaultMode;
  mode.value = defaultMode === 'CURRENT' ? 'page'
    : defaultMode === 'GENERAL' ? 'general' : 'library';
  const type = serverSettings.value?.defaultScope;
  const id = serverSettings.value?.defaultScopeId;
  if (type === 'FOLDER' || type === 'TAG') {
    scopeKey.value = scopeKeyFor(type, id);
    addScopeIfMissing(scopeKey.value, type, id);
  }
  if (mode.value === 'page') {
    scopeKey.value = 'all';
  }
}

async function loadScopeOptions() {
  const options: ScopeOption[] = [{ key: 'all', label: '全部资料', type: 'ALL' }];
  if (!connected.value) {
    scopeOptions.value = options;
    return;
  }
  const [folders, tags, teams, taxonomy] = await Promise.allSettled([
    getFolders(),
    getTags(),
    getTeams(),
    getTeamTaxonomy(),
  ]);
  if (folders.status === 'fulfilled') {
    for (const folder of folders.value) {
      options.push({
        key: `folder:${folder.id}`,
        label: `文件夹 · ${folder.folderPath}`,
        type: 'FOLDER',
        id: folder.id,
      });
    }
  }
  if (tags.status === 'fulfilled') {
    for (const tag of tags.value) {
      options.push({
        key: `tag:${tag.id}`,
        label: `标签 · ${tag.name}`,
        type: 'TAG',
        id: tag.id,
      });
    }
  }
  if (teams.status === 'fulfilled') {
    for (const team of teams.value) {
      options.push({
        key: `team:${team.id}`,
        label: `团队 · ${team.name}`,
        type: 'TEAM',
        id: team.id,
      });
    }
  }
  if (taxonomy.status === 'fulfilled') {
    for (const tag of taxonomy.value.tags) {
      options.push({
        key: `team-tag:${tag.id}`,
        label: `团队标签 · ${tag.teamName}/${tag.name}`,
        type: 'TEAM_TAG',
        id: tag.id,
      });
    }
    for (const folder of taxonomy.value.folders) {
      options.push({
        key: `team-folder:${folder.id}`,
        label: `团队文件夹 · ${folder.teamName}/${folder.name}`,
        type: 'TEAM_FOLDER',
        id: folder.id,
      });
    }
  }
  scopeOptions.value = options;
  if (!options.some((item) => item.key === scopeKey.value)) {
    scopeKey.value = 'all';
  }
}

async function loadQuota() {
  if (!connected.value) return;
  try {
    quota.value = await getQuota();
  } catch {
    quota.value = null;
  }
}

async function loadConversations(page = 1, append = false) {
  if (!connected.value) return;
  if (append) historyLoadingMore.value = true;
  else historyLoading.value = true;
  try {
    const data = await getConversations(page, 20);
    conversations.value = append
      ? [...conversations.value, ...data.items]
      : data.items;
    conversationPage.value = page;
    conversationTotal.value = data.total;
  } catch {
    if (!append) {
      conversations.value = [];
      conversationTotal.value = 0;
    }
  } finally {
    historyLoading.value = false;
    historyLoadingMore.value = false;
  }
}

async function loadMoreConversations() {
  if (historyLoadingMore.value || conversations.value.length >= conversationTotal.value) return;
  await loadConversations(conversationPage.value + 1, true);
}

async function openConversation(conversation: Conversation) {
  if (streaming.value) return;
  historyOpen.value = false;
  tab.value = 'chat';
  conversationId.value = conversation.id;
  error.value = '';
  if (conversation.scopeType === 'GENERAL') {
    mode.value = 'general';
    scopeKey.value = 'all';
  } else {
    mode.value = 'library';
    scopeKey.value = scopeKeyFor(conversation.scopeType, conversation.scopeId);
    addScopeIfMissing(scopeKey.value, conversation.scopeType, conversation.scopeId);
  }
  try {
    const page = await getMessages(conversation.id, 100);
    messages.value = page.items
      .filter((message) => message.role !== 'SYSTEM')
      .map(toUiMessage);
    await scrollToBottom();
  } catch (ex) {
    error.value = errorMessage(ex);
  }
}

function toUiMessage(message: ChatMessage): UiMessage {
  return {
    id: message.id,
    role: message.role === 'USER' ? 'user' : 'assistant',
    content: message.content,
    citations: message.citations || [],
    feedback: message.feedback,
    status: message.status,
  };
}

function newChat() {
  if (streaming.value) cancel();
  conversationId.value = null;
  messages.value = [];
  error.value = '';
  lastQuestion.value = '';
  historyOpen.value = false;
  tab.value = 'chat';
  questionInput.value = '';
}

async function togglePanel() {
  if (panelOpen.value) {
    panelOpen.value = false;
    return;
  }
  positionPanel();
  panelOpen.value = true;
  await initialize();
  if (connected.value) {
    try {
      const plugin = await getPluginSettings();
      serverSettings.value = plugin;
      await updateSettings({ ballEnabled: plugin.ballEnabled });
      await refreshSettings();
    } catch {
      // 服务端偏好不可用时继续使用本地设置
    }
    await Promise.all([loadQuota(), loadConversations()]);
  }
  if (tab.value === 'save') updateSaveMeta();
}

async function refreshConnection() {
  await refreshSettings();
  if (!connected.value) {
    error.value = '还没有检测到连接，请先在设置页填入授权码。';
    return;
  }
  error.value = '';
  initialized.value = false;
  await initialize(true);
}

function openOptions() {
  void browser.runtime.sendMessage({ type: 'OPEN_OPTIONS' });
}

function openInNewTab(url: string) {
  void browser.runtime.sendMessage({ type: 'OPEN_URL', url }).catch(() => {
    window.open(url, '_blank', 'noopener,noreferrer');
  });
}

function openWeb() {
  if (!settings.value) return;
  openInNewTab(`${webBase(settings.value.apiBaseUrl)}/plugin`);
}

function openWebChat() {
  if (!settings.value) return;
  openInNewTab(`${webBase(settings.value.apiBaseUrl)}/chat`);
}

function switchTab(next: Tab) {
  tab.value = next;
  if (next === 'save') updateSaveMeta();
}

function setMode(next: Mode) {
  if (streaming.value || mode.value === next) return;
  mode.value = next;
  conversationId.value = null;
  messages.value = [];
  error.value = '';
  lastQuestion.value = '';
  if (next === 'page') updateSaveMeta();
}

function toggleHistory() {
  historyOpen.value = !historyOpen.value;
  if (historyOpen.value) void loadConversations();
}

async function scrollToBottom() {
  await nextTick();
  if (messagesEl.value) messagesEl.value.scrollTop = messagesEl.value.scrollHeight;
}

async function send(questionOverride?: string, appendUser = true) {
  const question = (questionOverride ?? questionInput.value).trim();
  if (!question || streaming.value) return;
  if (!connected.value) {
    panelOpen.value = true;
    return;
  }
  const pageMode = mode.value === 'page';
  const content = pageMode ? extractPageContent() : '';
  if (pageMode && content.length < 50) {
    error.value = '当前页面没有提取到有效正文，无法提问。';
    return;
  }
  if (!questionOverride || questionInput.value.trim() === question) {
    questionInput.value = '';
  }

  error.value = '';
  lastQuestion.value = question;
  if (appendUser) {
    messages.value.push({
      id: `local-user-${Date.now()}`,
      role: 'user',
      content: question,
      citations: [],
    });
  }
  const assistant = reactive<UiMessage>({
    id: `local-assistant-${Date.now()}`,
    role: 'assistant',
    content: '正在思考…',
    citations: [],
    pending: true,
  });
  messages.value.push(assistant);
  streaming.value = true;
  abortController.value = new AbortController();
  requestId.value = null;
  await scrollToBottom();

  const handlers = {
    onMeta: (meta: { requestId: string; conversationId?: string | null; messageId?: string | null }) => {
      requestId.value = meta.requestId;
      if (meta.conversationId) conversationId.value = meta.conversationId;
      if (meta.messageId) assistant.id = meta.messageId;
    },
    onCitations: (citations: Citation[]) => {
      assistant.citations = citations;
    },
    onDelta: (text: string) => {
      if (assistant.content === '正在思考…') assistant.content = '';
      assistant.content += text;
      void scrollToBottom();
    },
    onUsage: () => {
      void loadQuota();
    },
    onDone: () => {
      assistant.pending = false;
      assistant.status = 'SUCCESS';
      void loadConversations();
      void loadQuota();
    },
    onError: (message: string) => {
      assistant.pending = false;
      assistant.status = 'FAILED';
      if (!assistant.content || assistant.content === '正在思考…') {
        assistant.content = message || '回答失败';
      }
      error.value = message || '回答失败';
    },
  };

  try {
    if (pageMode) {
      await streamChat('/chat/page-stream', {
        url: location.href,
        title: pageTitle(),
        content,
        question,
      }, handlers, abortController.value.signal);
    } else {
      const scope: ChatScope = mode.value === 'general'
        ? { type: 'GENERAL', id: null }
        : { type: currentScope.value.type, id: currentScope.value.id ?? null };
      await streamChat('/chat/stream', {
        conversationId: conversationId.value,
        scope,
        question,
      }, handlers, abortController.value.signal);
    }
    if (assistant.pending) {
      assistant.pending = false;
      if (!assistant.content || assistant.content === '正在思考…') {
        assistant.content = '没有收到回答，请稍后重试。';
        assistant.status = 'FAILED';
      }
    }
  } catch (ex) {
    assistant.pending = false;
    if (abortController.value?.signal.aborted) {
      assistant.status = 'ABORTED';
      assistant.content = assistant.content === '正在思考…' ? '已取消。' : assistant.content;
    } else {
      assistant.status = 'FAILED';
      assistant.content = errorMessage(ex);
      error.value = assistant.content;
    }
  } finally {
    streaming.value = false;
    abortController.value = null;
    void scrollToBottom();
  }
}

function cancel() {
  abortController.value?.abort();
  if (requestId.value) {
    void cancelChat(requestId.value).catch(() => undefined);
  }
}

function retry(message: UiMessage) {
  if (!lastQuestion.value || streaming.value) return;
  const index = messages.value.findIndex((item) => item.id === message.id);
  if (index >= 0) messages.value.splice(index, 1);
  void send(lastQuestion.value, false);
}

function onComposerEnter(event: KeyboardEvent) {
  if (event.isComposing) return;
  event.preventDefault();
  void send();
}

function errorMessage(ex: unknown): string {
  return ex instanceof ApiError ? ex.message
    : ex instanceof Error ? ex.message : '操作失败，请稍后重试。';
}

async function submitFeedback(message: UiMessage, rating: 'UP' | 'DOWN') {
  if (!message.id || message.id.startsWith('local-')) return;
  try {
    await sendFeedback(message.id, rating);
    message.feedback = rating;
  } catch (ex) {
    error.value = errorMessage(ex);
  }
}

async function openArticle(citation: Citation) {
  try {
    if (citation.articleId) {
      const article = await getArticle(citation.articleId);
      if (article.url) {
        openInNewTab(article.url);
        return;
      }
    }
  } catch {
    // 资料不可用时退回到网页端资料库
  }
  if (settings.value) {
    openInNewTab(`${webBase(settings.value.apiBaseUrl)}/library`);
  }
}

function updateSaveMeta() {
  saveTitle.value = pageTitle();
  saveMeta.value = `${location.href} · 约 ${extractPageContent().length.toLocaleString()} 字`;
}

async function savePage() {
  if (streaming.value || saveState.value === 'saving') return;
  const content = extractPageContent();
  if (!content || content.length < 50) {
    saveResult.value = '当前页没有提取到有效正文。';
    saveState.value = 'error';
    return;
  }
  saveState.value = 'saving';
  saveResult.value = '';
  try {
    const data = await collectPage({
      url: location.href,
      title: pageTitle(),
      content,
    });
    saveResult.value = data.duplicate
      ? `已经收藏过这篇资料（#${data.articleId}）。`
      : `已收藏并索引（#${data.articleId}），可以去网页端资料库查看。`;
    saveState.value = 'ok';
  } catch (ex) {
    saveResult.value = errorMessage(ex);
    saveState.value = 'error';
  }
}

async function rename(conversation: Conversation) {
  const title = window.prompt('重命名会话', conversation.title || '');
  if (!title || title.trim() === conversation.title) return;
  try {
    await renameConversation(conversation.id, title.trim());
    await loadConversations();
  } catch (ex) {
    error.value = errorMessage(ex);
  }
}

async function remove(conversation: Conversation) {
  if (!window.confirm(`删除会话「${conversation.title || '未命名'}」？`)) return;
  try {
    await deleteConversation(conversation.id);
    if (conversationId.value === conversation.id) newChat();
    await loadConversations();
  } catch (ex) {
    error.value = errorMessage(ex);
  }
}

function matchesShortcut(event: KeyboardEvent, shortcut?: string | null): boolean {
  if (!shortcut) return false;
  const parts = String(shortcut).toLowerCase().split('+').map((part) => part.trim());
  const key = parts.pop();
  if (!key || event.key.toLowerCase() !== key) return false;
  if (parts.includes('ctrl') !== event.ctrlKey) return false;
  if (parts.includes('shift') !== event.shiftKey) return false;
  if (parts.includes('alt') !== event.altKey) return false;
  if (parts.includes('meta') !== event.metaKey) return false;
  return true;
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && panelOpen.value) {
    event.preventDefault();
    panelOpen.value = false;
    return;
  }
  if (isBlacklisted(serverSettings.value)) return;
  if (matchesShortcut(event, serverSettings.value?.shortcut)) {
    event.preventDefault();
    void togglePanel();
  }
}

function onRuntimeMessage(message: unknown): boolean {
  if ((message as { type?: string } | null)?.type === 'TOGGLE_PANEL') {
    void togglePanel();
    return true;
  }
  return false;
}

let storageListener:
  | ((changes: Record<string, { newValue?: unknown }>, area: string) => void)
  | null = null;

onMounted(() => {
  void initialize();
  document.addEventListener('keydown', onKeydown, true);
  window.addEventListener('resize', onWindowResize);
  browser.runtime.onMessage.addListener(onRuntimeMessage);
  storageListener = (changes, area) => {
    if (area !== 'local') return;
    if (changes.apiBaseUrl || changes.shiyeUser) {
      initialized.value = false;
      void initialize(true);
      return;
    }
    if (changes.shiyeAccessToken || changes.shiyeRefreshToken) {
      void refreshSettings().then(() => {
        if (!connected.value) {
          initialized.value = false;
          void initialize(true);
        }
      });
      return;
    }
    if (changes.ballEnabled) {
      void refreshSettings();
    }
  };
  browser.storage.onChanged.addListener(storageListener);
});

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown, true);
  window.removeEventListener('resize', onWindowResize);
  browser.runtime.onMessage.removeListener(onRuntimeMessage);
  if (storageListener) browser.storage.onChanged.removeListener(storageListener);
  abortController.value?.abort();
});
</script>

<template>
  <div v-if="visible" class="shiye-root">
    <div
      v-if="panelOpen"
      class="panel"
      :class="{ resizing, dragging: panelDragging }"
      :style="panelStyle"
    >
      <div
        class="panel-head"
        title="拖动标题栏移动面板"
        @pointerdown="startPanelDrag"
        @pointermove="onPanelDragMove"
        @pointerup="endPanelDrag"
        @pointercancel="endPanelDrag"
      >
        <span class="brand">
          <span class="brand-mark">拾</span>
          <span class="brand-name">拾页<span>SHIYE</span></span>
        </span>
        <span v-if="settings?.shiyeUser" class="head-email" :title="settings.shiyeUser.email">
          {{ settings.shiyeUser.email }}
        </span>
        <button v-if="connected" class="icon-btn" title="在网页端打开" @click="openWebChat">↗</button>
        <button class="icon-btn" title="插件设置" @click="openOptions">⚙</button>
        <button
          v-if="panelManualPosition"
          class="icon-btn"
          title="恢复自动位置"
          @click="resetPanelPosition"
        >⟲</button>
        <button class="icon-btn" title="收起面板" @click="panelOpen = false">—</button>
      </div>

      <div v-if="!connected" class="auth-view">
        <p>先在拾页网页端生成一次性授权码，再到插件设置里连接账号。</p>
        <div class="auth-actions">
          <button class="btn primary" @click="openWeb">打开拾页网页端</button>
          <button class="btn" @click="openOptions">打开插件设置</button>
          <button class="btn" @click="refreshConnection">刷新连接状态</button>
        </div>
        <p v-if="error" class="hint error-text">{{ error }}</p>
        <p class="hint">连接后即可使用资料库问答、当前页问答、会话历史和收藏当前页。</p>
      </div>

      <template v-else>
        <div class="tabs">
          <button :class="{ active: tab === 'chat' }" @click="switchTab('chat')">问答</button>
          <button :class="{ active: tab === 'save' }" @click="switchTab('save')">收藏当前页</button>
        </div>

        <template v-if="tab === 'chat'">
          <div class="toolbar">
            <div class="mode-switch">
              <button
                :class="{ active: mode === 'library' }"
                :disabled="streaming"
                @click="setMode('library')"
              >资料库</button>
              <button
                :class="{ active: mode === 'page' }"
                :disabled="streaming"
                @click="setMode('page')"
              >当前页</button>
              <button
                :class="{ active: mode === 'general' }"
                :disabled="streaming"
                @click="setMode('general')"
              >通用</button>
            </div>
            <span class="toolbar-spacer" />
            <span v-if="quota" class="quota" :title="quotaTitle">{{ quotaText }}</span>
            <button class="icon-btn" title="会话历史" @click="toggleHistory">🕘</button>
            <button class="icon-btn" title="新对话" @click="newChat">＋</button>
          </div>

          <div v-if="mode === 'library'" class="scope-row">
            <select v-model="scopeKey" :disabled="streaming">
              <option v-for="option in scopeOptions" :key="option.key" :value="option.key">
                {{ option.label }}
              </option>
            </select>
          </div>

          <div v-if="historyOpen" class="history">
            <div v-if="historyLoading" class="history-empty">加载中…</div>
            <div v-else-if="!conversations.length" class="history-empty">还没有会话记录</div>
            <template v-else>
              <div
                v-for="item in conversations"
                :key="item.id"
                class="history-row"
                :class="{ active: item.id === conversationId }"
                @click="openConversation(item)"
              >
                <span class="history-title">{{ item.title || '未命名会话' }}</span>
                <span class="history-time">{{ formatTime(item.updatedAt) }}</span>
                <span class="history-actions">
                  <button title="重命名" @click.stop="rename(item)">✎</button>
                  <button title="删除" @click.stop="remove(item)">🗑</button>
                </span>
              </div>
            </template>
            <button
              v-if="!historyLoading && conversations.length < conversationTotal"
              class="history-more"
              :disabled="historyLoadingMore"
              @click="loadMoreConversations"
            >{{ historyLoadingMore ? '加载中…' : '加载更多' }}</button>
          </div>

          <div class="chat-pane">
            <div ref="messagesEl" class="messages">
              <div v-if="!messages.length" class="chat-empty">
                <span class="empty-mark">拾</span>
                <b>问点什么？</b>
                <p>回答只基于你资料库里的内容，并尽量给出引用。</p>
              </div>
              <div v-for="message in messages" :key="message.id" class="msg" :class="message.role">
                <div class="msg-role">
                  {{ message.role === 'user' ? '你' : '拾页' }}
                  <span v-if="message.pending"> · 回答中…</span>
                  <span v-else-if="message.status === 'ABORTED'"> · 已停止</span>
                </div>
                <div class="bubble">{{ message.content }}</div>
                <div v-if="message.citations.length" class="citations">
                  <button
                    v-for="(citation, index) in message.citations"
                    :key="citation.chunkId || index"
                    class="cite"
                    @click="openArticle(citation)"
                  >
                    <b>[{{ citation.rank || index + 1 }}] {{ citation.title || '引用资料' }}</b>
                    <span>{{ citation.quote }}</span>
                  </button>
                </div>
                <div v-if="message.role === 'assistant' && !message.pending" class="msg-tools">
                  <button
                    :class="{ active: message.feedback === 'UP' }"
                    @click="submitFeedback(message, 'UP')"
                  >有用</button>
                  <button
                    :class="{ active: message.feedback === 'DOWN' }"
                    @click="submitFeedback(message, 'DOWN')"
                  >没用</button>
                  <button
                    v-if="message.status === 'FAILED' && lastQuestion"
                    @click="retry(message)"
                  >重试</button>
                </div>
              </div>
            </div>
            <div v-if="error" class="error-banner">{{ error }}</div>
            <div class="composer">
              <textarea
                v-model="questionInput"
                :disabled="streaming"
                :placeholder="placeholder"
                @keydown.enter.exact="onComposerEnter"
              />
              <div class="composer-actions">
                <button v-if="streaming" class="btn danger" @click="cancel">停止</button>
                <button
                  v-else
                  class="btn primary"
                  :disabled="!questionInput.trim()"
                  @click="send()"
                >发送</button>
              </div>
            </div>
            <p class="hint">{{ modeHint }}</p>
          </div>
        </template>

        <template v-else>
          <div class="save-pane">
            <p class="save-title">{{ saveTitle }}</p>
            <p class="save-meta">{{ saveMeta }}</p>
            <button
              class="btn primary"
              :disabled="saveState === 'saving'"
              @click="savePage"
            >{{ saveState === 'saving' ? '收藏中…' : '收藏并索引当前页' }}</button>
            <p v-if="saveResult" class="save-result" :class="saveState">{{ saveResult }}</p>
            <p class="hint">收藏后会抓取正文、切片并建立索引，成为资料库的一部分。</p>
          </div>
        </template>
      </template>

      <div class="resize-handle nw" title="拖动调整窗口大小" @pointerdown="startResize($event, 'nw')" @pointermove="onResizeMove" @pointerup="endResize" @pointercancel="endResize" />
      <div class="resize-handle ne" title="拖动调整窗口大小" @pointerdown="startResize($event, 'ne')" @pointermove="onResizeMove" @pointerup="endResize" @pointercancel="endResize" />
      <div class="resize-handle sw" title="拖动调整窗口大小" @pointerdown="startResize($event, 'sw')" @pointermove="onResizeMove" @pointerup="endResize" @pointercancel="endResize" />
      <div class="resize-handle se" title="拖动调整窗口大小" @pointerdown="startResize($event, 'se')" @pointermove="onResizeMove" @pointerup="endResize" @pointercancel="endResize" />
    </div>

    <button
      class="ball"
      :class="{ active: panelOpen, connected }"
      :style="ballStyle"
      :title="panelOpen ? '收起拾页' : '拖动移动，点击打开'"
      :aria-expanded="panelOpen"
      aria-label="拾页"
      @pointerdown="onBallPointerDown"
      @pointermove="onBallPointerMove"
      @pointerup="onBallPointerUp"
      @pointercancel="onBallPointerUp"
      @click="onBallClick"
    >
      <span class="ball-label">{{ panelOpen ? '收起' : '问一问' }}</span>
      <span class="ball-spark">✦</span>
      <span class="ball-glyph">拾</span>
      <span v-if="connected" class="ball-dot" />
    </button>
  </div>
</template>
