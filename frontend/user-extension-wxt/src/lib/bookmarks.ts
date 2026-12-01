import { browser } from 'wxt/browser';

export interface BookmarkNode {
  id: string;
  parentId?: string;
  title: string;
  url?: string;
  children?: BookmarkNode[];
}

export interface BrowserBookmarkFolder {
  id: string;
  title: string;
  path: string;
  depth: number;
  count: number;
  node: BookmarkNode;
}

export interface BookmarkLink {
  title: string;
  url: string;
  parentPath: string;
}

export function detectBrowser(): 'EDGE' | 'FIREFOX' | 'CHROME' {
  if (navigator.userAgent.includes('Edg/')) return 'EDGE';
  if (navigator.userAgent.includes('Firefox/')) return 'FIREFOX';
  return 'CHROME';
}

export async function loadBookmarkTree(): Promise<BookmarkNode[]> {
  return (await browser.bookmarks.getTree()) as unknown as BookmarkNode[];
}

export function countLinks(node: BookmarkNode): number {
  let count = 0;
  for (const child of node.children || []) {
    if (child.url) count += 1;
    if (child.children) count += countLinks(child);
  }
  return count;
}

export function flattenFolders(tree: BookmarkNode[]): BrowserBookmarkFolder[] {
  const folders: BrowserBookmarkFolder[] = [];
  const walk = (nodes: BookmarkNode[], depth: number, parentPath: string) => {
    for (const node of nodes) {
      if (node.url) continue;
      const isRoot = !node.parentId;
      const title = isRoot ? '全部书签' : node.title || '未命名文件夹';
      const path = isRoot ? title : parentPath ? `${parentPath}/${title}` : title;
      folders.push({ id: node.id, title, path, depth, count: countLinks(node), node });
      if (node.children) {
        walk(node.children, isRoot ? 1 : depth + 1, isRoot ? '' : path);
      }
    }
  };
  walk(tree, 0, '');
  return folders;
}

export function normalizeForDedup(raw: string): string | null {
  try {
    const url = new URL(raw);
    if (url.protocol !== 'http:' && url.protocol !== 'https:') return null;
    url.hash = '';
    const kept: Array<[string, string]> = [];
    for (const [key, value] of url.searchParams.entries()) {
      const lower = key.toLowerCase();
      if (lower.startsWith('utm_')) continue;
      if (['fbclid', 'gclid', 'yclid', 'mc_cid', 'mc_eid'].includes(lower)) continue;
      kept.push([key, value]);
    }
    kept.sort((a, b) => a[0].localeCompare(b[0]) || a[1].localeCompare(b[1]));
    url.search = '';
    for (const [key, value] of kept) url.searchParams.append(key, value);
    let path = url.pathname;
    if (path.length > 1 && path.endsWith('/')) path = path.slice(0, -1);
    return `${url.protocol}//${url.host.toLowerCase()}${path}${url.search}`;
  } catch {
    return null;
  }
}

export function collectLinks(
  folder: BrowserBookmarkFolder,
  recursive: boolean,
): BookmarkLink[] {
  const links: BookmarkLink[] = [];
  const seen = new Set<string>();
  const walk = (node: BookmarkNode, basePath: string) => {
    for (const child of node.children || []) {
      if (child.url) {
        const key = normalizeForDedup(child.url);
        if (!key || seen.has(key)) continue;
        seen.add(key);
        links.push({
          title: child.title || child.url,
          url: child.url,
          parentPath: basePath,
        });
      } else if (recursive && child.children) {
        walk(child, `${basePath}/${child.title || '未命名文件夹'}`);
      }
    }
  };
  walk(folder.node, folder.path);
  return links;
}

export function chunkLinks<T>(items: T[], size: number): T[][] {
  const chunks: T[][] = [];
  for (let index = 0; index < items.length; index += size) {
    chunks.push(items.slice(index, index + size));
  }
  return chunks;
}
