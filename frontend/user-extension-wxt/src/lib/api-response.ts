import { ApiError } from './api-error';
import type { ApiResult } from './types';

function parsePayload<T>(text: string): ApiResult<T> | null {
  if (!text) return null;
  try {
    return JSON.parse(text) as ApiResult<T>;
  } catch {
    return null;
  }
}

export async function parseApiResponse<T>(response: Response): Promise<T> {
  if (response.status === 204 || response.status === 205) {
    return undefined as T;
  }
  const text = await response.text();
  const payload = parsePayload<T>(text);
  if (!response.ok || !payload || payload.code !== 0) {
    throw new ApiError(
      payload?.message || `请求失败（${response.status}）`,
      response.status,
      payload?.code,
    );
  }
  return payload.data;
}
