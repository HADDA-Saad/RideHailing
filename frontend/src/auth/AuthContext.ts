import { createContext } from 'react';
import type { SessionUser } from '../api/types';

export interface AuthState {
  initializing: boolean;
  user: SessionUser | null;
  role: SessionUser['role'];
  error: string | null;
}

export const AuthContext = createContext<AuthState | null>(null);
