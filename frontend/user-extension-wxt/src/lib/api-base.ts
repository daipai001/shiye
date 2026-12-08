export function normalizeApiBase(input: string): string {
  const url = new URL(input);
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    throw new Error('API 地址必须是 http/https');
  }
  return input.replace(/\/+$/, '');
}
