import { beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';

const store = new Map<string, string>();
(globalThis as any).localStorage = {
  getItem: (k: string) => (store.has(k) ? store.get(k)! : null),
  setItem: (k: string, v: string) => void store.set(k, v),
  removeItem: (k: string) => void store.delete(k),
};
(globalThis as any).window = {
  dispatchEvent: () => true,
};

const { api, authStorage } = await import('../api.js');
import {
  PERSONAL_ACTIVITY_STATUSES,
  SCHEDULE_TYPES,
  buildHolidayStatusMap,
  canUpdateActivityStatus,
  formatYearMonth,
  getHolidayStatusForEntryAndDate,
  getManualCommitmentGroupSegments,
  isManualCommitmentGroupEntry,
  isValidIsoDateStr,
  isValidPersonalActivityStatus,
  isValidScheduleType,
  isValidYearMonthStr,
  normalizePersonalActivityStatus,
  normalizeScheduleType,
  normalizeTimetableEntry,
  resolveHolidayEntriesForDate,
  toWeekdayPatternItemInput,
  validateCommitmentGroupRequest,
} from './dailySchedule.js';
import {
  ScheduleStatusControls,
  ScheduleTypeBadge,
  getScheduleTypeMeta,
} from '../components/timetable/ScheduleStatusControls.js';
import type {
  CreateCommitmentGroupRequest,
  DashboardData,
  DataExportPayload,
  HolidayEntryStatus,
  TimetableEntry,
  WeekdayPatternBatchRequest,
} from '../types.js';

interface CapturedFetch {
  url: string;
  init?: RequestInit;
}

const captured: CapturedFetch[] = [];

function mockFetchResponse(status: number, body: unknown): void {
  (globalThis as any).fetch = async (url: string, init?: RequestInit) => {
    captured.push({ url, init });
    return new Response(body === undefined ? null : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    });
  };
}

beforeEach(() => {
  store.clear();
  captured.length = 0;
  authStorage.setToken('test-jwt-token');
});

// ---- Helper & validation tests -----------------------------------------------------------------

test('schedule type and status validators accept only valid values and normalize legacy shapes', () => {
  assert.deepEqual(SCHEDULE_TYPES, ['personal', 'fixed', 'break']);
  assert.deepEqual(PERSONAL_ACTIVITY_STATUSES, ['pending', 'done', 'delayed', 'not_done']);

  assert.equal(isValidScheduleType('personal'), true);
  assert.equal(isValidScheduleType('fixed'), true);
  assert.equal(isValidScheduleType('break'), true);
  assert.equal(isValidScheduleType('unknown'), false);

  assert.equal(normalizeScheduleType(undefined), 'personal');
  assert.equal(normalizeScheduleType('FIXED'), 'fixed');
  assert.equal(normalizeScheduleType('invalid'), 'personal');

  assert.equal(isValidPersonalActivityStatus('not_done'), true);
  assert.equal(isValidPersonalActivityStatus('completed'), false);

  assert.equal(normalizePersonalActivityStatus(undefined, 'personal'), 'pending');
  assert.equal(normalizePersonalActivityStatus('done', 'personal'), 'done');
  assert.equal(normalizePersonalActivityStatus('done', 'fixed'), 'pending');
  assert.equal(normalizePersonalActivityStatus('done', 'break'), 'pending');

  assert.equal(canUpdateActivityStatus(undefined), true);
  assert.equal(canUpdateActivityStatus('personal'), true);
  assert.equal(canUpdateActivityStatus('fixed'), false);
  assert.equal(canUpdateActivityStatus('break'), false);
});

test('normalizeTimetableEntry preserves backward compatibility with legacy entries', () => {
  const legacy: TimetableEntry = {
    id: 'entry-legacy',
    dayOfWeek: 1,
    date: '2026-12-07',
    title: 'DSA',
    startTime: '09:00',
    endTime: '10:00',
  };
  const normalized = normalizeTimetableEntry(legacy);
  assert.equal(normalized.scheduleType, 'personal');
  assert.equal(normalized.status, 'pending');
  assert.equal(normalized.title, 'DSA');

  const fixedWithBadStatus = normalizeTimetableEntry({
    ...legacy,
    scheduleType: 'fixed',
    status: 'done',
  });
  assert.equal(fixedWithBadStatus.scheduleType, 'fixed');
  assert.equal(fixedWithBadStatus.status, 'pending');
});

test('holiday status lookup and map handle independent dates and default to pending', () => {
  const records: HolidayEntryStatus[] = [
    {
      id: 's1',
      holidayEntryId: 'he-1',
      date: '2026-12-10',
      status: 'done',
      updatedAt: '2026-12-10T10:00:00Z',
    },
    {
      id: 's2',
      holidayEntryId: 'he-1',
      date: '2026-12-15',
      status: 'delayed',
      updatedAt: '2026-12-15T10:00:00Z',
    },
  ];

  assert.equal(getHolidayStatusForEntryAndDate(records, 'he-1', '2026-12-10'), 'done');
  assert.equal(getHolidayStatusForEntryAndDate(records, 'he-1', '2026-12-15'), 'delayed');
  assert.equal(getHolidayStatusForEntryAndDate(records, 'he-1', '2026-12-20'), 'pending');

  const map = buildHolidayStatusMap(records);
  assert.equal(map.get('he-1|2026-12-10'), 'done');
  assert.equal(map.get('he-1|2026-12-15'), 'delayed');
});

test('date/month formatting and commitment group validation enforce constraints', () => {
  assert.equal(isValidYearMonthStr('2026-12'), true);
  assert.equal(isValidYearMonthStr('2026-13'), false);
  assert.equal(isValidIsoDateStr('2026-12-05'), true);
  assert.equal(isValidIsoDateStr('2026-02-30'), false);
  assert.equal(formatYearMonth('2026-12-05'), '2026-12');
  assert.equal(formatYearMonth('bad-date'), null);

  const validReq: CreateCommitmentGroupRequest = {
    month: '2026-12',
    date: '2026-12-10',
    segments: [
      { title: 'College', startTime: '09:00', endTime: '11:00' },
      { title: 'College', startTime: '11:00', endTime: '13:00' },
    ],
  };
  assert.equal(validateCommitmentGroupRequest(validReq), null);

  assert.ok(
    validateCommitmentGroupRequest({
      ...validReq,
      date: '2026-11-10',
    })
  );
  assert.ok(
    validateCommitmentGroupRequest({
      ...validReq,
      segments: [],
    })
  );
  assert.ok(
    validateCommitmentGroupRequest({
      ...validReq,
      segments: [
        { title: 'College', startTime: '09:00', endTime: '12:00' },
        { title: 'College', startTime: '11:30', endTime: '13:00' },
      ],
    })
  );
  assert.ok(
    validateCommitmentGroupRequest({
      ...validReq,
      segments: [{ title: 'College', startTime: '12:00', endTime: '11:00' }],
    })
  );
});

// ---- API client integration tests --------------------------------------------------------------

test('api.updateTimetableEntryStatus sends PATCH /api/timetable/entry/{id}/status with auth', async () => {
  mockFetchResponse(200, {
    id: 'entry-1',
    dayOfWeek: 1,
    date: '2026-12-07',
    title: 'DSA',
    startTime: '09:00',
    endTime: '10:00',
    scheduleType: 'personal',
    status: 'done',
  });

  const res = await api.updateTimetableEntryStatus('entry-1', 'done');
  assert.equal(res.status, 'done');
  assert.equal(captured[0].url, '/api/timetable/entry/entry-1/status');
  assert.equal(captured[0].init?.method, 'PATCH');
  assert.deepEqual(JSON.parse(String(captured[0].init?.body)), { status: 'done' });
  assert.equal((captured[0].init?.headers as Record<string, string>)['Authorization'], 'Bearer test-jwt-token');
});

test('api.updateHolidayEntryStatus and api.getHolidayStatuses handle requests and responses', async () => {
  mockFetchResponse(200, {
    holidayEntryId: 'he-1',
    date: '2026-12-10',
    status: 'delayed',
    updatedAt: '2026-12-10T12:00:00Z',
  });

  const updated = await api.updateHolidayEntryStatus('he-1', '2026-12-10', 'delayed');
  assert.equal(updated.status, 'delayed');
  assert.equal(captured[0].url, '/api/timetable/holiday-entry/he-1/status');
  assert.equal(captured[0].init?.method, 'PATCH');
  assert.deepEqual(JSON.parse(String(captured[0].init?.body)), {
    date: '2026-12-10',
    status: 'delayed',
  });

  mockFetchResponse(200, [
    {
      id: 'hes-1',
      holidayEntryId: 'he-1',
      date: '2026-12-10',
      status: 'delayed',
      updatedAt: '2026-12-10T12:00:00Z',
    },
  ]);

  const list = await api.getHolidayStatuses('2026-12');
  assert.equal(list.length, 1);
  assert.equal(list[0].status, 'delayed');
  assert.equal(captured[1].url, '/api/timetable/holiday-statuses?month=2026-12');
});

test('api commitment-group CRUD methods send expected HTTP requests and parse responses', async () => {
  const groupId = 'grp-1';
  mockFetchResponse(200, {
    commitmentGroupId: groupId,
    entries: [
      {
        id: 'e-1',
        dayOfWeek: 4,
        date: '2026-12-10',
        title: 'College',
        startTime: '09:00',
        endTime: '11:00',
        scheduleType: 'fixed',
        status: 'pending',
        commitmentGroupId: groupId,
      },
    ],
  });

  const created = await api.createCommitmentGroup({
    month: '2026-12',
    date: '2026-12-10',
    segments: [{ title: 'College', startTime: '09:00', endTime: '11:00' }],
  });
  assert.equal(created.commitmentGroupId, groupId);
  assert.equal(captured[0].url, '/api/timetable/commitment-group');
  assert.equal(captured[0].init?.method, 'POST');

  mockFetchResponse(200, {
    commitmentGroupId: groupId,
    entries: [],
  });
  await api.updateCommitmentGroup(groupId, {
    month: '2026-12',
    date: '2026-12-10',
    segments: [{ title: 'College Lab', startTime: '10:00', endTime: '12:00' }],
  });
  assert.equal(captured[1].url, '/api/timetable/commitment-group/grp-1');
  assert.equal(captured[1].init?.method, 'PUT');

  mockFetchResponse(200, { success: true, deletedCount: 2 });
  const delWithDate = await api.deleteCommitmentGroup(groupId, '2026-12', '2026-12-10');
  assert.equal(delWithDate.deletedCount, 2);
  assert.equal(captured[2].url, '/api/timetable/commitment-group/grp-1?month=2026-12&date=2026-12-10');
  assert.equal(captured[2].init?.method, 'DELETE');

  mockFetchResponse(200, { success: true, deletedCount: 2 });
  await api.deleteCommitmentGroup(groupId, '2026-12');
  assert.equal(captured[3].url, '/api/timetable/commitment-group/grp-1?month=2026-12');
});

test('api.updateWeekdayPatternsBatch sends POST /api/timetable/weekday-patterns/batch', async () => {
  const req: WeekdayPatternBatchRequest = {
    month: '2026-12',
    patterns: [
      {
        dayOfWeek: 1,
        patternItems: [
          {
            id: 'pi-1',
            title: 'DSA',
            startTime: '09:00',
            endTime: '10:00',
            scheduleType: 'personal',
          },
        ],
      },
    ],
  };

  mockFetchResponse(200, {
    id: 'tt-1',
    userId: 'u-1',
    month: '2026-12',
    type: 'normal',
    entries: [],
    updatedAt: '2026-12-05T00:00:00Z',
  });

  const tt = await api.updateWeekdayPatternsBatch(req);
  assert.equal(tt.month, '2026-12');
  assert.equal(captured[0].url, '/api/timetable/weekday-patterns/batch');
  assert.equal(captured[0].init?.method, 'POST');
  assert.deepEqual(JSON.parse(String(captured[0].init?.body)), req);
});

test('new timetable API methods surface backend validation errors cleanly', async () => {
  mockFetchResponse(400, { error: 'Only personal activities support completion status updates' });
  await assert.rejects(api.updateTimetableEntryStatus('fixed-1', 'done'), {
    message: 'Only personal activities support completion status updates',
  });

  mockFetchResponse(400, { error: 'Overlaps existing entry' });
  await assert.rejects(
    api.createCommitmentGroup({
      month: '2026-12',
      date: '2026-12-10',
      segments: [{ title: 'College', startTime: '09:00', endTime: '11:00' }],
    }),
    { message: 'Overlaps existing entry' }
  );
});

test('DashboardData and DataExportPayload type contracts accept both new and legacy fields', () => {
  const dashSample: Pick<DashboardData, 'currentActivity' | 'todaySchedule'> = {
    currentActivity: {
      type: 'timetable',
      title: 'College',
      timeRange: '09:00 - 11:00',
      scheduleType: 'fixed',
      status: 'pending',
    },
    todaySchedule: [
      {
        id: 'e1',
        dayOfWeek: 1,
        title: 'College',
        startTime: '09:00',
        endTime: '11:00',
        scheduleType: 'fixed',
        status: 'pending',
        commitmentGroupId: 'grp-1',
      },
      {
        id: 'e2',
        dayOfWeek: 1,
        title: 'Legacy Entry',
        startTime: '14:00',
        endTime: '15:00',
      },
    ],
  };
  assert.equal(dashSample.todaySchedule.length, 2);

  const exportSample: Pick<DataExportPayload, 'holidayEntryStatuses' | 'timetableMonths'> = {
    holidayEntryStatuses: [
      {
        id: 'hes-1',
        holidayEntryId: 'he-1',
        holidayDate: '2026-12-25',
        status: 'done',
        updatedAt: '2026-12-25T10:00:00Z',
      },
    ],
    timetableMonths: [
      {
        id: 'm1',
        month: '2026-12',
        type: 'normal',
        entries: dashSample.todaySchedule,
        updatedAt: '2026-12-05T00:00:00Z',
      },
    ],
  };
  assert.equal(exportSample.holidayEntryStatuses?.[0].status, 'done');
});

// ---- Phase C UI helper & component rendering tests ---------------------------------------------

test('toWeekdayPatternItemInput preserves id, scheduleType, commitmentGroupId and omits status', () => {
  const converted = toWeekdayPatternItemInput({
    id: 'pi-123',
    title: 'College',
    startTime: '09:00',
    endTime: '11:00',
    categoryId: 'cat-1',
    scheduleType: 'fixed',
    commitmentGroupId: 'grp-1',
  });

  assert.equal(converted.id, 'pi-123');
  assert.equal(converted.scheduleType, 'fixed');
  assert.equal(converted.commitmentGroupId, 'grp-1');
  assert.equal('status' in converted, false);
});

test('resolveHolidayEntriesForDate merges per-date statuses without mutating template', () => {
  const templateEntries = [
    { id: 'he-1', title: 'Reading', startTime: '09:00', endTime: '10:00', scheduleType: 'personal' as const },
    { id: 'he-2', title: 'Lunch', startTime: '13:00', endTime: '14:00', scheduleType: 'break' as const },
  ];
  const statuses: HolidayEntryStatus[] = [
    { id: 's1', holidayEntryId: 'he-1', date: '2026-12-10', status: 'done', updatedAt: '2026-12-10T10:00:00Z' },
    { id: 's2', holidayEntryId: 'he-1', date: '2026-12-15', status: 'delayed', updatedAt: '2026-12-15T10:00:00Z' },
    { id: 's3', holidayEntryId: 'he-2', date: '2026-12-10', status: 'done', updatedAt: '2026-12-10T13:00:00Z' },
  ];

  const dec10 = resolveHolidayEntriesForDate(templateEntries, 4, '2026-12-10', statuses);
  assert.equal(dec10[0].status, 'done');
  assert.equal(dec10[0].isHolidayEntry, true);
  assert.equal(dec10[1].scheduleType, 'break');
  assert.equal(dec10[1].status, 'pending'); // break cannot take done

  const dec15 = resolveHolidayEntriesForDate(templateEntries, 2, '2026-12-15', statuses);
  assert.equal(dec15[0].status, 'delayed');

  const dec20 = resolveHolidayEntriesForDate(templateEntries, 0, '2026-12-20', statuses);
  assert.equal(dec20[0].status, 'pending');
});

test('ScheduleStatusControls renders status buttons only for personal activities and never for fixed/break', () => {
  assert.equal(getScheduleTypeMeta('personal').label, 'Personal');
  assert.equal(getScheduleTypeMeta('fixed').label, 'Fixed');
  assert.equal(getScheduleTypeMeta('break').label, 'Break');

  const personalHtml = renderToStaticMarkup(
    React.createElement(ScheduleStatusControls, {
      scheduleType: 'personal',
      status: 'delayed',
      onChangeStatus: () => {},
    })
  );
  assert.match(personalHtml, /Pending/);
  assert.match(personalHtml, /Done/);
  assert.match(personalHtml, /Delayed/);
  assert.match(personalHtml, /Not Done/);
  assert.match(personalHtml, /aria-pressed="true"/);

  const fixedHtml = renderToStaticMarkup(
    React.createElement(ScheduleStatusControls, {
      scheduleType: 'fixed',
      status: 'pending',
      onChangeStatus: () => {},
    })
  );
  assert.equal(fixedHtml, '');

  const breakHtml = renderToStaticMarkup(
    React.createElement(ScheduleStatusControls, {
      scheduleType: 'break',
      status: 'pending',
      onChangeStatus: () => {},
    })
  );
  assert.equal(breakHtml, '');

  const badgeHtml = renderToStaticMarkup(
    React.createElement(ScheduleTypeBadge, { scheduleType: 'fixed' })
  );
  assert.match(badgeHtml, /Fixed/);
});

test('isManualCommitmentGroupEntry and getManualCommitmentGroupSegments isolate manual groups from recurring entries', () => {
  const manualSeg1: TimetableEntry = {
    id: 'm1',
    dayOfWeek: 1,
    date: '2026-12-14',
    title: 'College',
    startTime: '09:00',
    endTime: '11:00',
    isOverride: true,
    scheduleType: 'fixed',
    commitmentGroupId: 'grp-manual',
  };
  const manualSeg2: TimetableEntry = {
    ...manualSeg1,
    id: 'm2',
    startTime: '12:00',
    endTime: '14:00',
  };
  const otherManualGroup: TimetableEntry = {
    ...manualSeg1,
    id: 'm3',
    startTime: '15:00',
    endTime: '16:00',
    commitmentGroupId: 'grp-other',
  };
  const recurringWithGroupId: TimetableEntry = {
    id: 'r1',
    dayOfWeek: 1,
    date: '2026-12-14',
    title: 'Recurring Lab',
    startTime: '17:00',
    endTime: '18:00',
    isOverride: false,
    patternItemId: 'pi-1',
    scheduleType: 'fixed',
    commitmentGroupId: 'grp-manual',
  };
  const holidayEntry: TimetableEntry = {
    ...manualSeg1,
    id: 'h1',
    isHolidayEntry: true,
  };

  assert.equal(isManualCommitmentGroupEntry(manualSeg1), true);
  assert.equal(isManualCommitmentGroupEntry(recurringWithGroupId), false);
  assert.equal(isManualCommitmentGroupEntry(holidayEntry), false);

  const segments = getManualCommitmentGroupSegments(
    [manualSeg1, manualSeg2, otherManualGroup, recurringWithGroupId, holidayEntry],
    'grp-manual'
  );
  assert.deepEqual(
    segments.map(s => s.id),
    ['m1', 'm2']
  );
});
