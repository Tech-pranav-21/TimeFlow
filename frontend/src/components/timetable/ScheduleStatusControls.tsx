import React from 'react';
import { Check, Clock, AlertCircle, XCircle, Play } from 'lucide-react';
import {
  canUpdateActivityStatus,
  normalizePersonalActivityStatus,
  normalizeScheduleType,
} from '../../lib/dailySchedule.js';
import type { PersonalActivityStatus, ScheduleType } from '../../types.js';
import { Badge, cn } from '../ui/index.js';

const SCHEDULE_TYPE_META: Record<
  ScheduleType,
  { label: string; tone: 'brand' | 'info' | 'neutral' }
> = {
  personal: { label: 'Personal', tone: 'brand' },
  fixed: { label: 'Fixed', tone: 'info' },
  break: { label: 'Break', tone: 'neutral' },
};

const STATUS_OPTIONS: Array<{
  value: PersonalActivityStatus;
  label: string;
  shortLabel: string;
  activeClass: string;
  Icon: React.FC<{ className?: string }>;
}> = [
  {
    value: 'pending',
    label: 'Pending',
    shortLabel: 'Pending',
    activeClass: 'border-line-strong bg-surface text-ink shadow-xs',
    Icon: Clock,
  },
  {
    value: 'done',
    label: 'Done',
    shortLabel: 'Done',
    activeClass:
      'border-emerald-300 bg-emerald-50 text-emerald-800 dark:border-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-200',
    Icon: Check,
  },
  {
    value: 'delayed',
    label: 'Delayed',
    shortLabel: 'Delayed',
    activeClass:
      'border-amber-300 bg-amber-50 text-amber-800 dark:border-amber-700 dark:bg-amber-950/60 dark:text-amber-200',
    Icon: AlertCircle,
  },
  {
    value: 'not_done',
    label: 'Not Done',
    shortLabel: 'Not Done',
    activeClass:
      'border-rose-300 bg-rose-50 text-rose-800 dark:border-rose-700 dark:bg-rose-950/60 dark:text-rose-200',
    Icon: XCircle,
  },
];

export function getScheduleTypeMeta(scheduleType?: ScheduleType) {
  return SCHEDULE_TYPE_META[normalizeScheduleType(scheduleType)];
}

export const ScheduleTypeBadge: React.FC<{ scheduleType?: ScheduleType }> = ({ scheduleType }) => {
  const meta = getScheduleTypeMeta(scheduleType);
  return <Badge tone={meta.tone}>{meta.label}</Badge>;
};

interface ScheduleStatusControlsProps {
  scheduleType?: ScheduleType;
  status?: PersonalActivityStatus;
  busy?: boolean;
  compact?: boolean;
  onChangeStatus: (nextStatus: PersonalActivityStatus) => void;
}

export const ScheduleStatusControls: React.FC<ScheduleStatusControlsProps> = ({
  scheduleType,
  status,
  busy = false,
  compact = false,
  onChangeStatus,
}) => {
  if (!canUpdateActivityStatus(scheduleType)) {
    return null;
  }

  const currentStatus = normalizePersonalActivityStatus(status, scheduleType);

  return (
    <div
      role="group"
      aria-label="Activity status"
      className="flex flex-wrap items-center gap-1.5"
    >
      {STATUS_OPTIONS.map(opt => {
        const isActive = currentStatus === opt.value;
        const Icon = opt.Icon;
        return (
          <button
            key={opt.value}
            type="button"
            disabled={busy}
            aria-pressed={isActive}
            onClick={() => {
              if (!isActive) {
                onChangeStatus(opt.value);
              }
            }}
            className={cn(
              'inline-flex items-center justify-center gap-1 rounded-control border font-medium transition-colors',
              'min-h-11 px-2.5 text-xs sm:min-h-7 sm:px-2 sm:py-0.5',
              compact && 'sm:min-h-6 sm:px-1.5 sm:text-[11px]',
              isActive
                ? opt.activeClass
                : 'border-line bg-surface-sunken/60 text-ink-muted hover:border-line-strong hover:text-ink',
              busy && 'cursor-not-allowed opacity-60'
            )}
          >
            <Icon aria-hidden="true" className="h-3.5 w-3.5 shrink-0" />
            <span>{opt.shortLabel}</span>
          </button>
        );
      })}
    </div>
  );
};

export type ExecutionPhase =
  | 'before_start'
  | 'ready_to_start'
  | 'in_progress_on_time'
  | 'in_progress_delayed'
  | 'done'
  | 'not_done';

export interface ExecutionControlState {
  phase: ExecutionPhase;
  canStart: boolean;
  startDisabledReason?: string;
}

export function getExecutionControlState(params: {
  scheduleType?: ScheduleType;
  status?: PersonalActivityStatus;
  startedAt?: string;
  executionTiming?: 'on_time' | 'delayed';
  entryDate: string;
  startTime: string;
  endTime: string;
  todayStr: string;
  nowHhMm: string;
}): ExecutionControlState {
  if (!canUpdateActivityStatus(params.scheduleType)) {
    return { phase: 'before_start', canStart: false };
  }
  const status = normalizePersonalActivityStatus(params.status, params.scheduleType);
  if (status === 'done') {
    return { phase: 'done', canStart: false };
  }
  if (status === 'not_done') {
    return { phase: 'not_done', canStart: false };
  }
  if (params.startedAt) {
    return {
      phase: params.executionTiming === 'delayed' || status === 'delayed'
        ? 'in_progress_delayed'
        : 'in_progress_on_time',
      canStart: false,
    };
  }
  if (params.entryDate > params.todayStr) {
    return {
      phase: 'before_start',
      canStart: false,
      startDisabledReason: `Available on ${params.entryDate} at ${params.startTime}`,
    };
  }
  if (params.entryDate < params.todayStr) {
    return { phase: 'not_done', canStart: false };
  }
  if (params.nowHhMm < params.startTime) {
    return {
      phase: 'before_start',
      canStart: false,
      startDisabledReason: `Starts at ${params.startTime}`,
    };
  }
  if (params.nowHhMm >= params.endTime) {
    return { phase: 'not_done', canStart: false };
  }
  return { phase: 'ready_to_start', canStart: true };
}

interface ScheduleExecutionControlsProps {
  scheduleType?: ScheduleType;
  status?: PersonalActivityStatus;
  startedAt?: string;
  executionTiming?: 'on_time' | 'delayed';
  entryDate: string;
  startTime: string;
  endTime: string;
  todayStr: string;
  nowHhMm: string;
  busy?: boolean;
  onStart: () => void;
}

export const ScheduleExecutionControls: React.FC<ScheduleExecutionControlsProps> = ({
  scheduleType,
  status,
  startedAt,
  executionTiming,
  entryDate,
  startTime,
  endTime,
  todayStr,
  nowHhMm,
  busy = false,
  onStart,
}) => {
  if (!canUpdateActivityStatus(scheduleType)) {
    return null;
  }

  const state = getExecutionControlState({
    scheduleType,
    status,
    startedAt,
    executionTiming,
    entryDate,
    startTime,
    endTime,
    todayStr,
    nowHhMm,
  });

  if (state.phase === 'done') {
    return (
      <div className="flex flex-wrap items-center gap-1.5">
        <Badge tone="success">
          Done{executionTiming === 'delayed' ? ' (Delayed start)' : executionTiming === 'on_time' ? ' (On Time)' : ''}
        </Badge>
      </div>
    );
  }

  if (state.phase === 'not_done') {
    return (
      <div className="flex flex-wrap items-center gap-1.5">
        <Badge tone="danger">Not Done</Badge>
      </div>
    );
  }

  if (state.phase === 'in_progress_on_time' || state.phase === 'in_progress_delayed') {
    return (
      <div className="flex flex-wrap items-center gap-1.5">
        <Badge tone={state.phase === 'in_progress_delayed' ? 'warning' : 'brand'}>
          {state.phase === 'in_progress_delayed' ? 'Started · Delayed' : 'Started · On Time'}
        </Badge>
        <span className="text-[11px] text-ink-muted">Auto-completes at {endTime}</span>
      </div>
    );
  }

  const isAfterStart = entryDate === todayStr && nowHhMm > startTime && nowHhMm < endTime;

  return (
    <div className="flex flex-wrap items-center gap-2">
      <Badge tone="neutral">Pending</Badge>
      <button
        type="button"
        disabled={busy || !state.canStart}
        title={state.startDisabledReason}
        aria-label={state.startDisabledReason ? `Start (${state.startDisabledReason})` : 'Start activity'}
        onClick={onStart}
        className={cn(
          'inline-flex items-center justify-center gap-1.5 rounded-control border font-semibold transition-colors',
          'min-h-11 px-3 text-xs sm:min-h-8 sm:px-2.5',
          state.canStart
            ? isAfterStart
              ? 'border-amber-300 bg-amber-50 text-amber-800 hover:bg-amber-100'
              : 'border-brand-300 bg-brand-50 text-brand-700 hover:bg-brand-100'
            : 'border-line bg-surface-sunken/60 text-ink-subtle cursor-not-allowed opacity-70',
          busy && 'cursor-not-allowed opacity-60'
        )}
      >
        <Play aria-hidden="true" className="h-3.5 w-3.5 shrink-0" />
        <span>{isAfterStart ? 'Start (Delayed)' : 'Start'}</span>
      </button>
    </div>
  );
};
