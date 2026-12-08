import { describe, expect, it } from 'vitest';
import { parseApiResponse } from './api-response';

describe('parseApiResponse', () => {
  it('returns data for a successful result', async () => {
    const response = new Response(
      JSON.stringify({ code: 0, message: 'OK', data: { id: '1', email: 'test@example.com' } }),
      { status: 200 },
    );

    await expect(parseApiResponse(response)).resolves.toEqual({
      id: '1',
      email: 'test@example.com',
    });
  });

  it('throws ApiError with payload message and code', async () => {
    const response = new Response(
      JSON.stringify({ code: 40001, message: '参数错误', data: null }),
      { status: 400 },
    );

    await expect(parseApiResponse(response)).rejects.toMatchObject({
      name: 'ApiError',
      status: 400,
      code: 40001,
      message: '参数错误',
    });
  });

  it('throws for a non-json body', async () => {
    const response = new Response('<html>gateway error</html>', { status: 502 });

    await expect(parseApiResponse(response)).rejects.toMatchObject({
      name: 'ApiError',
      status: 502,
    });
  });

  it('returns undefined for 204 responses', async () => {
    const response = new Response(null, { status: 204 });

    await expect(parseApiResponse(response)).resolves.toBeUndefined();
  });
});
