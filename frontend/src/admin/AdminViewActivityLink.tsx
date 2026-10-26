import React from 'react';
import { Activity } from 'lucide-react';
import { adminUserActivityPath, isPlainLeftClick } from './adminRoute.js';
import { adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 6: the "View Activity" action on a User Management card. A real anchor (like
 * the header navigation) so Ctrl/Cmd-click still opens the user's activity in a new tab; an ordinary
 * click opens it in place. Read-only: it navigates, it never calls an account-changing endpoint.
 * Styled like the card's other (non-destructive) action buttons (UI/UX pass: through the shared admin button classes).
 */
export interface AdminViewActivityLinkProps {
  userId: string;
  username: string;
  onOpen: (userId: string) => void;
}

export const AdminViewActivityLink: React.FC<AdminViewActivityLinkProps> = ({ userId, username, onOpen }) => (
  <a
    href={adminUserActivityPath(userId)}
    aria-label={`View activity for ${username}`}
    onClick={e => {
      if (!isPlainLeftClick(e)) return;
      e.preventDefault();
      onOpen(userId);
    }}
    className={adminButton('secondary', 'sm')}
  >
    <Activity aria-hidden="true" className="h-3.5 w-3.5" />
    View Activity
  </a>
);
