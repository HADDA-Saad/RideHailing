import { useState, type FormEvent } from 'react';
import { Navigate } from 'react-router-dom';
import type { Role } from '../api/types';
import { useAuth } from '../auth/useAuth';
import { authService } from '../services/authService';

export function RegisterPage() {
  const { user, initializing } = useAuth();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  if (initializing) return <p>Checking your session?</p>;
  if (!user) return <Navigate to="/login" replace />;
  if (user.onboardingCompleted) return <Navigate to="/dashboard" replace />;

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = new FormData(event.currentTarget);
    setPending(true);
    setError('');
    try {
      await authService.onboard(fields.get('role') as Role, {
        name: String(fields.get('name')), phone: String(fields.get('phone')),
      });
      authService.login();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not save your profile.');
      setPending(false);
    }
  }

  return <main className="auth-card">
    <h1>Set up your profile</h1>
    <p>{user.email}</p>
    {error && <p role="alert">{error}</p>}
    <form onSubmit={submit}>
      <label>Account type <select name="role"><option value="RIDER">Rider</option><option value="DRIVER">Driver</option></select></label>
      <label>Name <input name="name" required maxLength={120} autoComplete="name" /></label>
      <label>Phone <input name="phone" type="tel" required maxLength={40} autoComplete="tel" /></label>
      <button className="button" disabled={pending}>Save profile</button>
    </form>
  </main>;
}
