import { useEffect, useState } from 'react';
import type { User } from '../../types.js';
import { formatDemoTimeRemaining } from '../../lib/demoSession.js';

// TIMEFLOW-FIX-30 Stage 3: a live "time left" label for the Demo Mode badge. Recomputed every 30s from
// user.demoExpiresAt (set once at session start) rather than driven by a server push - purely a client-side display
// refresh, the backend remains the sole authority on whether the session is actually still valid
// (JwtAuthenticationFilter). Moved out of Navbar unchanged so the mobile drawer can show it too.
export function useDemoTimeLabel(user: User | null | undefined): string | null {
  const [label, setLabel] = useState<string | null>(null);
  useEffect(() => {
    if (!user?.isDemo || !user?.demoExpiresAt) {
      setLabel(null);
      return;
    }
    const expiresAt = user.demoExpiresAt;
    const update = () => setLabel(formatDemoTimeRemaining(expiresAt));
    update();
    const interval = setInterval(update, 30_000);
    return () => clearInterval(interval);
  }, [user?.isDemo, user?.demoExpiresAt]);
  return label;
}
