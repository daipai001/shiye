import { ApiError } from './api-error';

export interface ProxyApiRequest {
  type: 'SHIYE_API_REQUEST';
  path: string;
  method: string;
  headers: Record<string, string>;
  body: string | null;
}

export interface ProxyApiResponse {
  ok: boolean;
  status: number;
  text?: string;
  message?: string;
  code?: number;
}

export type SendProxyMessage = (message: ProxyApiRequest) => Promise<ProxyApiResponse | undefined>;

function headerRecord(headers?: HeadersInit): Record<string, string> {
  const record: Record<string, string> = {};
  new Headers(headers).forEach((value, key) => {
    record[key] = value;
  });
  return record;
}

export async function proxyFetchWith(
  sendMessage: SendProxyMessage,
  path: string,
  options: RequestInit,
): Promise<Response> {
  const result = await sendMessage({
    type: 'SHIYE_API_REQUEST',
    path,
    method: options.method || 'GET',
    headers: headerRecord(options.headers),
    body: typeof options.body === 'string' ? options.body : null,
  });
  if (!result) {
    throw new ApiError('扩展后台没有响应，请重新加载插件', 0);
  }
  if (!result.ok) {
    throw new ApiError(result.message || '请求失败', result.status || 0, result.code);
  }
  if (result.status === 204 || result.status === 205 || result.status === 304) {
    return new Response(null, { status: result.status });
  }
  return new Response(result.text || '', {
    status: result.status,
    headers: { 'Content-Type': 'application/json' },
  });
}
