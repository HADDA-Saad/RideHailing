import { Outlet } from 'react-router-dom';
import { useState } from 'react';
import { authService } from '../services/authService';
import { useAuth } from '../auth/useAuth';

export function AppLayout() {
  const { role } = useAuth();
  const [error, setError] = useState('');

  async function handleLogout() {
    setError('');
    try {
      await authService.logout();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not sign out.');
    }
  }

  return (
    <div className="shell">
      <header className="shell__header">
        <span className="shell__brand">RideHailing</span>
        <div className="shell__actions">
          {role && <span className="shell__role">{role}</span>}
          <button className="button button--ghost" onClick={handleLogout}>
            Log out
          </button>
        </div>
      </header>
      <main className="shell__main">
        {error && <p role="alert">{error}</p>}
        <Outlet />
      </main>
    </div>
  );
}
