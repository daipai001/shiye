import { describe, expect, it } from 'vitest';
import { ApiError } from './api-error';
import { errorMessage } from './errors';

describe('errorMessage', () => {
  it('uses ApiError messages', () => {
    expect(errorMessage(new ApiError('登录已失效', 401, 40101))).toBe('登录已失效');
  });

  it('uses native error messages', () => {
    expect(errorMessage(new Error('network down'))).toBe('network down');
  });

  it('falls back for unknown values', () => {
    expect(errorMessage({ nope: true })).toBe('操作失败，请稍后重试。');
  });
});
