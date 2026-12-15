import { type AxiosAdapter } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { httpClient } from '../api/httpClient';
import { authService } from './authService';
import { profileService } from './profileService';

describe('API services', () => {
  const adapter = vi.fn<AxiosAdapter>();

  beforeEach(() => {
    localStorage.clear();
    httpClient.defaults.adapter = adapter;
  });

  function respondWith(data: unknown, status = 200) {
    adapter.mockImplementation(async (config) => ({
      config, data, status, statusText: 'OK', headers: {},
    }));
  }

  function lastRequest() {
    const calls = adapter.mock.calls;
    return calls[calls.length - 1][0];
  }


  it('loads the session from /me', async () => {
    const session = { userId: 1, email: 'rider@example.test', role: 'RIDER', onboardingCompleted: true };
    respondWith(session);
    expect(await authService.me()).toEqual(session);
    expect(httpClient.getUri(lastRequest())).toBe('/api/me');
  });

  it.each(['RIDER', 'DRIVER'] as const)('onboards a %s with business fields only', async (role) => {
    const profile = { name: 'Test User', phone: '0600000000' };
    respondWith({headerName: 'X-CSRF-TOKEN', token: 'csrf'});
    await authService.onboard(role, profile);
    expect(httpClient.getUri(lastRequest())).toBe('/api/onboarding/' + role.toLowerCase());
    expect(JSON.parse(lastRequest().data)).toEqual(profile);
  });

  it.each(['RIDER', 'DRIVER'] as const)('loads the %s profile from its role-specific endpoint', async (role) => {
    const profile = { id: 1, name: 'Test User', email: 'test@example.com', phone: '0600000000' };
    respondWith(profile);
    expect(await profileService.getMyProfile(role)).toEqual(profile);
    expect(httpClient.getUri(lastRequest())).toBe(`/api/${role === 'RIDER' ? 'riders' : 'drivers'}/me`);
    expect(lastRequest().method).toBe('get');
  });
});
