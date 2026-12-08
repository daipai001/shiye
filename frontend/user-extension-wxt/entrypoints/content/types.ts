import type { ChatScopeType, Citation } from '../../src/lib/types';

export type Mode = 'library' | 'page' | 'general';
export type Tab = 'chat' | 'save';

export interface ScopeOption {
  key: string;
  label: string;
  type: ChatScopeType;
  id?: string | null;
}

export interface UiMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  citations: Citation[];
  feedback?: 'UP' | 'DOWN' | null;
  status?: string;
  pending?: boolean;
}
