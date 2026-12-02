import { browser } from 'wxt/browser';
import type { PluginSettings, TokenResponse, UserSummary } from './types';

export const DEFAULT_API = 'https://shiye.myhyw.asia/api/v1';

export interface AutoSyncFolder {
  browser: string;
  folderId: string;
  folderPath: string;
  recursive: boolean;
}

export interface BallPosition {
  x: number;
  y: number;
}

export interface ExtensionSettings {
  apiBaseUrl: string;
  ballEnabled: boolean;
  defaultMode: PluginSettings['defaultMode'];
  defaultScope: PluginSettings['defaultScope'];
  autoSyncEnabled: boolean;
  autoSyncFolder: AutoSyncFolder | null;
  browserFallbackEnabled: boolean;
  shiyeAccessToken: string;
  shiyeRefreshToken: string;
  shiyeUser: UserSummary | null;
  ballPosition: BallPosition | null;
  panelAnchorRight: boolean;
  panelAnchorBottom: boolean;
  panelWidth: number;
  panelHeight: number;
}

export const DEFAULTS: ExtensionSettings = {
  apiBaseUrl: DEFAULT_API,
  ballEnabled: true,
  defaultMode: 'LIBRARY',
  defaultScope: 'ALL',
  autoSyncEnabled: false,
  autoSyncFolder: null,
  browserFallbackEnabled: false,
  shiyeAccessToken: '',
  shiyeRefreshToken: '',
  shiyeUser: null,
  ballPosition: null,
  panelAnchorRight: true,
  panelAnchorBottom: true,
  panelWidth: 480,
  panelHeight: 640,
};

export async function getSettings(): Promise<ExtensionSettings> {
  const stored = (await browser.storage.local.get(DEFAULTS)) as Partial<ExtensionSettings>;
  return { ...DEFAULTS, ...stored };
}

export async function updateSettings(patch: Partial<ExtensionSettings>): Promise<void> {
  await browser.storage.local.set(patch);
}

export async function setAuth(data: TokenResponse): Promise<void> {
  await updateSettings({
    shiyeAccessToken: data.accessToken,
    shiyeRefreshToken: data.refreshToken,
    shiyeUser: data.user,
  });
}

export async function updateTokens(
  data: Pick<TokenResponse, 'accessToken' | 'refreshToken'>,
): Promise<void> {
  await updateSettings({
    shiyeAccessToken: data.accessToken,
    shiyeRefreshToken: data.refreshToken,
  });
}

export async function clearAuth(): Promise<void> {
  await browser.storage.local.remove([
    'shiyeAccessToken',
    'shiyeRefreshToken',
    'shiyeUser',
  ]);
}

export function isConnected(settings: ExtensionSettings): boolean {
  return Boolean(settings.shiyeAccessToken && settings.shiyeUser?.email);
}

export function webBase(apiBaseUrl: string): string {
  return apiBaseUrl.replace(/\/api\/v1\/?$/, '');
}
