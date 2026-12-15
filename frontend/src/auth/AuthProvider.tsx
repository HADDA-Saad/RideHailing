import { useEffect, useState, type ReactNode } from 'react';
import { RequestError, setUnauthorizedHandler } from '../api/httpClient';
import type { SessionUser } from '../api/types';
import { authService } from '../services/authService';
import { AuthContext } from './AuthContext';
import { clearLegacySession } from './sessionStore';

export function AuthProvider({ children }: { children: ReactNode }) {
  const [initializing, setInitializing] = useState(true);
  const [user, setUser] = useState<SessionUser | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    clearLegacySession();
    setUnauthorizedHandler(() => setUser(null));
    authService.me()
      .then((session) => { if (active) setUser(session); })
      .catch((failure: RequestError) => {
        if (active && failure.status !== 401) setError(failure.message);
      })
      .finally(() => { if (active) setInitializing(false); });
    return () => {
      active = false;
      setUnauthorizedHandler();
    };
  }, []);

  return <AuthContext.Provider value={{ initializing, user, role: user?.role ?? null, error }}>
    {children}
  </AuthContext.Provider>;
}
