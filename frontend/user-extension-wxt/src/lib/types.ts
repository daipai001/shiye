export interface ApiResult<T> {
  code: number;
  message: string;
  data: T;
}

export interface PageResult<T> {
  items: T[];
  total: number;
  page: number;
  pageSize: number;
}

export interface UserSummary {
  id: string;
  email: string;
  displayName: string;
  avatarUrl?: string | null;
  status: string;
  emailVerified: boolean;
  createdAt: string;
}

export interface TokenResponse {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
  tokenType: string;
  user: UserSummary;
}

export interface PluginSettings {
  ballEnabled: boolean;
  defaultMode: 'LIBRARY' | 'CURRENT' | 'GENERAL';
  defaultScope: 'ALL' | 'FOLDER' | 'TAG';
  defaultScopeId: string | null;
  shortcut?: string | null;
  siteBlacklist: string[];
}

export interface Quota {
  month: string;
  tokenQuota: number;
  tokensUsed: number;
  tokenRemaining: number;
  costQuota: number;
  costUsed: number;
  costRemaining: number;
  resetAt: string;
}

export interface Conversation {
  id: string;
  title: string;
  scopeType: string;
  scopeId?: string | null;
  model?: string | null;
  lastMessage?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface Citation {
  rank?: number;
  index?: number;
  articleId: string;
  chunkId: string;
  title?: string | null;
  quote?: string | null;
  score?: number | null;
  charStart?: number | null;
  charEnd?: number | null;
}

export interface ChatMessage {
  id: string;
  role: 'USER' | 'ASSISTANT' | 'SYSTEM';
  content: string;
  model?: string | null;
  status?: string;
  promptTokens?: number;
  completionTokens?: number;
  firstTokenMs?: number | null;
  latencyMs?: number | null;
  citations?: Citation[];
  feedback?: 'UP' | 'DOWN' | null;
  createdAt: string;
}

export interface BookmarkFolder {
  id: string;
  browser: string;
  folderId: string;
  folderPath: string;
  isPrimary: boolean;
  autoSync: boolean;
  lastSyncedAt?: string | null;
}

export interface TagOption {
  id: string;
  name: string;
  color?: string | null;
  articleCount?: number;
}

export interface TeamOption {
  id: string;
  name: string;
  myRole?: string | null;
}

export interface TeamTagOption {
  id: string;
  name: string;
  color?: string | null;
  teamId: string;
  teamName: string;
}

export interface TeamFolderOption {
  id: string;
  name: string;
  teamId: string;
  teamName: string;
}

export interface TeamTaxonomyOptions {
  tags: TeamTagOption[];
  folders: TeamFolderOption[];
}

export interface ImportTask {
  id: string;
  folderPath: string;
  status: string;
  total: number;
  success: number;
  failed: number;
  skipped: number;
  errorCode?: string | null;
  createdAt: string;
  finishedAt?: string | null;
}

export interface ImportItem {
  id: string;
  status: string;
  title?: string | null;
  url: string;
  folderPath?: string | null;
  articleId?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
}

export type ChatScopeType =
  | 'ALL'
  | 'ARTICLE'
  | 'FOLDER'
  | 'TAG'
  | 'GENERAL'
  | 'TEAM'
  | 'TEAM_TAG'
  | 'TEAM_FOLDER';

export interface ChatScope {
  type: ChatScopeType;
  id?: string | null;
}

export interface ChatRequest {
  conversationId?: string | null;
  scope: ChatScope;
  question: string;
}

export interface PageChatRequest {
  url: string;
  title: string;
  content: string;
  question: string;
}

export interface ChatMeta {
  requestId: string;
  conversationId?: string | null;
  messageId?: string | null;
}

export interface ChatUsage {
  promptTokens: number;
  completionTokens: number;
  totalTokens?: number;
  cost: number;
  currency?: string;
  estimated?: boolean;
}

export interface ChatDone {
  finishReason?: string;
}

export interface StreamHandlers {
  onMeta?: (meta: ChatMeta) => void;
  onCitations?: (citations: Citation[]) => void;
  onDelta?: (text: string) => void;
  onUsage?: (usage: ChatUsage) => void;
  onDone?: (done: ChatDone) => void;
  onError?: (message: string, code?: string) => void;
}
