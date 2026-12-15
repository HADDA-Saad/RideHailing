import { Navigate, useSearchParams } from 'react-router-dom';
import { useAuth } from '../auth/useAuth';
import { authService } from '../services/authService';

export function LoginPage() {
  const { user, error } = useAuth();
  const [params] = useSearchParams();
  if (user) return <Navigate to={user.onboardingCompleted ? '/dashboard' : '/register'} replace />;

  return <main className="auth-card">
    <h1>QuickRide</h1>
    {error && <p role="alert">{error}</p>}
    {params.has('error') && <p role="alert">Sign-in could not be completed. Check your account or try again.</p>}
    <p>Sign in or create an account through Keycloak.</p>
    <button className="button" onClick={authService.login}>Continue to sign in</button>
  </main>;
}
