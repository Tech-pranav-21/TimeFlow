import type { AdminAccountStatus } from './adminApi.js';
import { adminBadge } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 6: how an account status is shown. These two maps used to live inside
 * AdminUsersPage.tsx; they moved here, unchanged, so the new User Activity view shows the same
 * status with exactly the same label and colours as User Management - one presentation of one
 * status, not two copies that could drift apart.
 *
 * UI/UX pass: the colours now come from the shared admin badge tones, and each badge has a small dot in front of its
 * word. The word is still what says "Active", "Temporarily banned" or "Disabled"; the dot and the tint only reinforce it.
 */
const WITH_DOT = 'gap-1.5 before:h-1.5 before:w-1.5 before:shrink-0 before:rounded-full before:bg-current before:content-[""]';

export const statusStyles: Record<AdminAccountStatus, string> = {
  ACTIVE: adminBadge('success', WITH_DOT),
  TEMPORARILY_BANNED: adminBadge('warning', WITH_DOT),
  DISABLED: adminBadge('danger', WITH_DOT),
};

export const statusLabels: Record<AdminAccountStatus, string> = {
  ACTIVE: 'Active',
  TEMPORARILY_BANNED: 'Temporarily banned',
  DISABLED: 'Disabled',
};
