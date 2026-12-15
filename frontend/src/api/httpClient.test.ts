import { AxiosError, type AxiosAdapter } from 'axios';
import { beforeEach, expect, it, vi } from 'vitest';
import { httpClient, setUnauthorizedHandler } from './httpClient';

const adapter = vi.fn<AxiosAdapter>();
beforeEach(() => {
  adapter.mockReset();
  httpClient.defaults.adapter = adapter;
  setUnauthorizedHandler();
});

it('gets a CSRF token before sending an unsafe request with cookies', async () => {
  adapter.mockImplementation(async (config) => ({
    config, data: { headerName: 'X-CSRF-TOKEN', token: 'csrf' }, status: 200, statusText: 'OK', headers: {},
  }));
  await httpClient.patch('/rides/1/complete');
  expect(adapter.mock.calls.map(([request]) => request.url)).toEqual(['/csrf', '/rides/1/complete']);
  const request = adapter.mock.calls[1][0];
  expect(request.withCredentials).toBe(true);
  expect(request.headers.get('X-CSRF-TOKEN')).toBe('csrf');
  expect(request.headers.has('Authorization')).toBe(false);
});

it.each([401, 403, 503])('clears auth only for HTTP 401, received %s', async (status) => {
  const unauthorized = vi.fn();
  setUnauthorizedHandler(unauthorized);
  adapter.mockImplementation(async (config) => {
    throw new AxiosError('error', undefined, config, null,
      { config, data: {}, status, statusText: 'Error', headers: {} });
  });
  await expect(httpClient.get('/me')).rejects.toMatchObject({ status });
  expect(unauthorized).toHaveBeenCalledTimes(status === 401 ? 1 : 0);
});
