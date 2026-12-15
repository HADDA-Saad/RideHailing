import { getCsrf, httpClient } from '../api/httpClient';
import type { Role, SessionUser } from '../api/types';

export const authService = {
  async me(): Promise<SessionUser> {
    return (await httpClient.get<SessionUser>('/me')).data;
  },

  async onboard(role: Role, profile: { name: string; phone: string }): Promise<void> {
    await httpClient.post('/onboarding/' + role.toLowerCase(), profile);
  },

  login(): void {
    window.location.assign('/oauth2/authorization/keycloak');
  },

  async logout(): Promise<void> {
    const csrf = await getCsrf();
    const form = document.createElement('form');
    form.method = 'POST';
    form.action = '/logout';
    const field = document.createElement('input');
    field.type = 'hidden';
    field.name = csrf.parameterName;
    field.value = csrf.token;
    form.append(field);
    document.body.append(form);
    form.submit();
  },
};
