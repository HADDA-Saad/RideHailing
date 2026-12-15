import axios, { AxiosError } from 'axios';

export const httpClient = axios.create({
  baseURL: '/api',
  withCredentials: true,
});

interface CsrfMetadata {
  headerName: string;
  parameterName: string;
  token: string;
}

export async function getCsrf(): Promise<CsrfMetadata> {
  const { data } = await httpClient.get<CsrfMetadata>('/csrf');
  return data;
}

httpClient.interceptors.request.use(async (config) => {
  if (['post', 'put', 'patch', 'delete'].includes(config.method ?? '')) {
    const csrf = await getCsrf();
    config.headers.set(csrf.headerName, csrf.token);
  }
  return config;
});

let onUnauthorized: (() => void) | undefined;
export function setUnauthorizedHandler(handler?: () => void): void {
  onUnauthorized = handler;
}

export class RequestError extends Error {
  constructor(message: string, readonly status?: number) {
    super(message);
  }
}

httpClient.interceptors.response.use(undefined, (error: AxiosError<{detail?: string}>) => {
  const status = error.response?.status;
  if (status === 401) onUnauthorized?.();
  const fallback = status === 401 ? 'Sign in to continue.'
    : status === 403 ? 'You are not allowed to do that.'
    : status === 503 ? 'The service is temporarily unavailable. Try again shortly.'
    : 'The request could not be completed.';
  return Promise.reject(new RequestError(error.response?.data?.detail ?? fallback, status));
});
