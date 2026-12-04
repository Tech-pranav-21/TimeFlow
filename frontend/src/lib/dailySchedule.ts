import type {
  CommitmentGroupSegment,
  CreateCommitmentGroupRequest,
  DayOfWeek,
  HolidayEntryStatus,
  HolidaySchedule,
  PersonalActivityStatus,
  ScheduleType,
  TimetableEntry,
  TimetablePatternItem,
  UpdateCommitmentGroupRequest,
  WeekdayPatternItemInput,
} from '../types.js';
import { monthStrOf } from './appDate.js';
import { parseHhMm } from './timetableTasks.js';

export const SCHEDULE_TYPES: readonly ScheduleType[] = ['personal', 'fixed', 'break'];

export const PERSONAL_ACTIVITY_STATUSES: readonly PersonalActivityStatus[] = [
  'pending',
  'done',
  'delayed',
  'not_done',
];

export function isValidScheduleType(value: unknown): value is ScheduleType {
  return typeof value === 'string' && (SCHEDULE_TYPES as readonly string[]).includes(value);
}

export function normalizeScheduleType(value: unknown): ScheduleType {
  if (value == null || value === '') return 'personal';
  if (typeof value === 'string') {
    const normalized = value.trim().toLowerCase();
    if (isValidScheduleType(normalized)) return normalized;
  }
  return 'personal';
}

export function isValidPersonalActivityStatus(value: unknown): value is PersonalActivityStatus {
  return typeof value === 'string' && (PERSONAL_ACTIVITY_STATUSES as readonly string[]).includes(value);
}

export function normalizePersonalActivityStatus(
  value: unknown,
  scheduleType?: unknown
): PersonalActivityStatus {
  const resolvedType = normalizeScheduleType(scheduleType);
  if (resolvedType !== 'personal') {
    return 'pending';
  }
  if (typeof value === 'string') {
    const normalized = value.trim().toLowerCase();
    if (isValidPersonalActivityStatus(normalized)) return normalized;
  }
  return 'pending';
}

export function canUpdateActivityStatus(scheduleType?: unknown): boolean {
  return normalizeScheduleType(scheduleType) === 'personal';
}

export function normalizeTimetableEntry<T extends TimetableEntry>(
  entry: T
): T & { scheduleType: ScheduleType; status: PersonalActivityStatus } {
  const scheduleType = normalizeScheduleType(entry.scheduleType);
  const status = normalizePersonalActivityStatus(entry.status, scheduleType);
  return {
    ...entry,
    scheduleType,
    status,
  };
}

export function holidayStatusKey(holidayEntryId: string, date: string): string {
  return `${holidayEntryId}|${date}`;
}

export function buildHolidayStatusMap(
  statuses: readonly HolidayEntryStatus[]
): Map<string, PersonalActivityStatus> {
  const map = new Map<string, PersonalActivityStatus>();
  for (const item of statuses) {
    if (item.holidayEntryId && item.date && isValidPersonalActivityStatus(item.status)) {
      map.set(holidayStatusKey(item.holidayEntryId, item.date), item.status);
    }
  }
  return map;
}

export function getHolidayStatusForEntryAndDate(
  statuses: readonly HolidayEntryStatus[],
  holidayEntryId: string,
  date: string
): PersonalActivityStatus {
  const found = statuses.find(
    s => s.holidayEntryId === holidayEntryId && s.date === date
  );
  return found && isValidPersonalActivityStatus(found.status) ? found.status : 'pending';
}

export function isValidYearMonthStr(value: string): boolean {
  const match = /^(\d{4})-(\d{2})$/.exec(value.trim());
  if (!match) return false;
  const month = Number(match[2]);
  return month >= 1 && month <= 12;
}

export function isValidIsoDateStr(value: string): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value.trim());
  if (!match) return false;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const d = new Date(Date.UTC(year, month - 1, day));
  return (
    d.getUTCFullYear() === year &&
    d.getUTCMonth() === month - 1 &&
    d.getUTCDate() === day
  );
}

export function formatYearMonth(dateStr: string): string | null {
  if (!isValidIsoDateStr(dateStr)) return null;
  return monthStrOf(dateStr.trim());
}

export function validateCommitmentGroupSegments(
  segments: readonly CommitmentGroupSegment[]
): string | null {
  if (!segments || segments.length === 0) {
    return 'At least one segment is required.';
  }

  const parsed: Array<{ start: number; end: number }> = [];
  for (const seg of segments) {
    if (!seg.title || !seg.title.trim()) {
      return 'Each segment requires a title.';
    }
    const start = parseHhMm(seg.startTime);
    const end = parseHhMm(seg.endTime);
    if (start === null || end === null) {
      return 'Each segment requires valid HH:mm startTime and endTime.';
    }
    if (end <= start) {
      return 'Segment endTime must be after startTime.';
    }
    parsed.push({ start, end });
  }

  for (let i = 0; i < parsed.length; i++) {
    for (let j = i + 1; j < parsed.length; j++) {
      if (parsed[i].start < parsed[j].end && parsed[j].start < parsed[i].end) {
        return 'Commitment group segments must not overlap.';
      }
    }
  }

  return null;
}

export function validateCommitmentGroupRequest(
  request: CreateCommitmentGroupRequest | UpdateCommitmentGroupRequest
): string | null {
  if (!isValidYearMonthStr(request.month)) {
    return 'Month must be in YYYY-MM format.';
  }
  if (!isValidIsoDateStr(request.date)) {
    return 'Date must be a valid YYYY-MM-DD calendar date.';
  }
  if (monthStrOf(request.date.trim()) !== request.month.trim()) {
    return 'Date must belong to the selected month.';
  }
  return validateCommitmentGroupSegments(request.segments);
}

/**
 * Converts a TimetablePatternItem (or input) into a WeekdayPatternItemInput,
 * preserving id, scheduleType, and commitmentGroupId, and never sending status.
 */
export function toWeekdayPatternItemInput(
  item: Pick<
    TimetablePatternItem,
    'title' | 'startTime' | 'endTime' | 'categoryId' | 'description' | 'scheduleType' | 'commitmentGroupId'
  > & { id?: string }
): WeekdayPatternItemInput {
  return {
    ...(item.id ? { id: item.id } : {}),
    title: item.title,
    startTime: item.startTime,
    endTime: item.endTime,
    categoryId: item.categoryId,
    description: item.description,
    scheduleType: normalizeScheduleType(item.scheduleType),
    ...(item.commitmentGroupId ? { commitmentGroupId: item.commitmentGroupId } : {}),
  };
}

/**
 * Materializes reusable HolidaySchedule entries for a specific calendar date,
 * normalizing scheduleType and merging any per-date HolidayEntryStatus overlay.
 */
export function resolveHolidayEntriesForDate(
  entries: HolidaySchedule['entries'],
  dayOfWeek: DayOfWeek,
  date: string,
  statuses: readonly HolidayEntryStatus[]
): TimetableEntry[] {
  const statusMap = buildHolidayStatusMap(statuses);
  return entries
    .map(e => {
      const scheduleType = normalizeScheduleType(e.scheduleType);
      const rawStatus = statusMap.get(holidayStatusKey(e.id, date));
      return normalizeTimetableEntry({
        ...e,
        dayOfWeek,
        date,
        isOverride: true,
        isHolidayEntry: true,
        scheduleType,
        status: rawStatus ?? 'pending',
      });
    })
    .sort((a, b) => a.startTime.localeCompare(b.startTime));
}

/**
 * Returns true only for materialized manual commitment-group segments
 * (isOverride = true, patternItemId absent, non-holiday, with commitmentGroupId).
 */
export function isManualCommitmentGroupEntry(
  entry: Pick<TimetableEntry, 'commitmentGroupId' | 'isOverride' | 'patternItemId' | 'isHolidayEntry'>
): boolean {
  return Boolean(!entry.isHolidayEntry && entry.commitmentGroupId && entry.isOverride && !entry.patternItemId);
}

/**
 * Returns all segments belonging to the same manual commitment group within a day's entries.
 */
export function getManualCommitmentGroupSegments(
  entries: readonly TimetableEntry[],
  groupId: string
): TimetableEntry[] {
  return entries.filter(e => isManualCommitmentGroupEntry(e) && e.commitmentGroupId === groupId);
}
