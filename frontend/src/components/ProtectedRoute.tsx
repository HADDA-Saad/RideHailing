import { Navigate } from 'react-router-dom';
import type { ReactNode } from 'react';
import { useAuth } from '../auth/useAuth';
import { Spinner } from './Spinner';

export function ProtectedRoute({ children }: { children: ReactNode }) {
  const { user, initializing, error } = useAuth();

  if (initializing) {
    return <Spinner label="Checking your session…" />;
  }

  if (error) return <p role="alert">{error}</p>;

  if (!user) {
    return <Navigate to="/login" replace />;
  }

  if (!user.onboardingCompleted) return <Navigate to="/register" replace />;
  return <>{children}</>;
}
