import { describe, expect, it } from 'vitest';
import { normalizeApiBase } from './api-base';

describe('normalizeApiBase', () => {
  it('keeps http and https bases', () => {
    expect(normalizeApiBase('https://shiye.myhyw.asia/api/v1')).toBe(
      'https://shiye.myhyw.asia/api/v1',
    );
    expect(normalizeApiBase('http://127.0.0.1:18080/api/v1')).toBe('http://127.0.0.1:18080/api/v1');
  });

  it('strips trailing slashes', () => {
    expect(normalizeApiBase('https://example.com/api/v1///')).toBe('https://example.com/api/v1');
  });

  it('rejects non-http protocols', () => {
    expect(() => normalizeApiBase('ftp://example.com/api')).toThrow('API 地址必须是 http/https');
  });

  it('rejects malformed URLs', () => {
    expect(() => normalizeApiBase('not a url')).toThrow();
  });
});
