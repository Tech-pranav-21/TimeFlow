import React from 'react';
import { Check, Clock, AlertCircle, XCircle } from 'lucide-react';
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
