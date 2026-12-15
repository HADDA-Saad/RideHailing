import { expect, it } from 'vitest';
import { clearLegacySession } from './sessionStore';

it('removes only obsolete authentication data from browser storage', () => {
  for (const store of [localStorage, sessionStorage]) {
    for (const key of ['ridehailing.token', 'ridehailing.role', 'ridehailing.userId', 'settings']) {
      store.setItem(key, 'test');
    }
  }
  clearLegacySession();
  for (const store of [localStorage, sessionStorage]) {
    expect(store.getItem('ridehailing.token')).toBeNull();
    expect(store.getItem('ridehailing.role')).toBeNull();
    expect(store.getItem('ridehailing.userId')).toBeNull();
    expect(store.getItem('settings')).toBe('test');
  }
});
