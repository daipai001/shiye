import { ApiError } from './api-error';

export function errorMessage(ex: unknown): string {
  if (ex instanceof ApiError) return ex.message;
  if (ex instanceof Error) return ex.message;
  return '操作失败，请稍后重试。';
}
