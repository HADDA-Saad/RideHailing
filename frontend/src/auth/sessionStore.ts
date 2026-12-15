export function clearLegacySession(): void {
  for (const key of ['ridehailing.token', 'ridehailing.role', 'ridehailing.userId']) {
    localStorage.removeItem(key);
    sessionStorage.removeItem(key);
  }
}
