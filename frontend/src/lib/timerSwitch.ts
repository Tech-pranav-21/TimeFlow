import type { ActiveTimer, TimeRecord } from '../types.js';

export interface StartTimerPayload {
  title: string;
  taskId?: string;
  timetableEntryId?: string;
  learningAreaId?: string;
  roadmapTopicId?: string;
  categoryId?: string;
  plannedMinutes: number;
}

export class TimerSwitchStartError extends Error {
  readonly stoppedRecord: TimeRecord;
  readonly causeError: unknown;

  constructor(stoppedRecord: TimeRecord, causeError: unknown) {
    const msg = causeError instanceof Error ? causeError.message : 'Failed to start new timer';
    super(msg);
    this.name = 'TimerSwitchStartError';
    this.stoppedRecord = stoppedRecord;
    this.causeError = causeError;
  }
}

export interface TimerSwitchResult {
  switchedFrom: ActiveTimer | null;
  stoppedRecord: TimeRecord | null;
  active: ActiveTimer;
}

export function isSameTimerTarget(
  currentActive: ActiveTimer | null,
  payload: StartTimerPayload
): boolean {
  if (!currentActive) return false;
  if (payload.taskId || currentActive.taskId) {
    return Boolean(payload.taskId && currentActive.taskId && payload.taskId === currentActive.taskId);
  }
  if (payload.timetableEntryId || currentActive.timetableEntryId) {
    return Boolean(
      payload.timetableEntryId &&
      currentActive.timetableEntryId &&
      payload.timetableEntryId === currentActive.timetableEntryId
    );
  }
  if (payload.roadmapTopicId || currentActive.roadmapTopicId) {
    return Boolean(
      payload.roadmapTopicId &&
      currentActive.roadmapTopicId &&
      payload.roadmapTopicId === currentActive.roadmapTopicId
    );
  }
  if (payload.learningAreaId && currentActive.learningAreaId) {
    return payload.learningAreaId === currentActive.learningAreaId;
  }
  return false;
}

/**
 * Safely switches from an already-active timer (e.g. Learning -> Task or Task -> Learning)
 * by stopping and persisting the current session before starting the next one.
 * - If stopping fails, the new timer is never started and the existing session remains intact.
 * - If stopping succeeds but starting the next timer fails, TimerSwitchStartError carries
 *   the saved TimeRecord so callers can sync UI state with the backend.
 */
export async function switchOrStartTimer(
  currentActive: ActiveTimer | null,
  payload: StartTimerPayload,
  deps: {
    stopCurrentTimer: () => Promise<TimeRecord>;
    startNewTimer: (p: StartTimerPayload) => Promise<ActiveTimer>;
  }
): Promise<TimerSwitchResult> {
  if (!currentActive) {
    const active = await deps.startNewTimer(payload);
    return { switchedFrom: null, stoppedRecord: null, active };
  }

  const stoppedRecord = await deps.stopCurrentTimer();

  try {
    const active = await deps.startNewTimer(payload);
    return { switchedFrom: currentActive, stoppedRecord, active };
  } catch (err) {
    throw new TimerSwitchStartError(stoppedRecord, err);
  }
}
