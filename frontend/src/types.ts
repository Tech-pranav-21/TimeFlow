export type Priority = 'low' | 'medium' | 'high' | 'urgent';
export type TaskStatus = 'pending' | 'in_progress' | 'completed';
export type DayOfWeek = 0 | 1 | 2 | 3 | 4 | 5 | 6; // 0 = Sunday, 1 = Monday, ... 6 = Saturday
export type ScheduleType = 'personal' | 'fixed' | 'break';
export type PersonalActivityStatus = 'pending' | 'done' | 'delayed' | 'not_done';

export interface User {
  id: string;
  email: string;
  username: string;
  createdAt: string;
  // TIMEFLOW-FIX-30 Stage 3 (Public Demo Mode). Present on every user object now (isDemo is
  // always a boolean), but demoExpiresAt is only ever set for a demo session - optional so
  // existing code that builds/mocks a User without these fields keeps compiling.
  isDemo?: boolean;
  demoExpiresAt?: string;
  // Phase 4: OTP Authentication & Email Verification
  emailVerified?: boolean;
}

export interface UserProfile {
  userId: string;
  fullName: string;
  username: string;
  email: string;
  position: string;
  role?: 'student' | 'office_worker' | 'professional' | 'freelancer' | 'general';
  mainGoal: string;
  typicalDayStartTime: string; // e.g. "08:00"
  typicalDayEndTime: string;   // e.g. "22:00"
  dailyProductivityGoalHours: number; // e.g. 6
  weeklyTargetHours?: number;
  workStyle?: string;
  primaryGoals?: string[];
  avatarUrl?: string;
  updatedAt: string;
}

export interface UserSettings {
  userId: string;
  timetableReminders: boolean;
  taskReminders: boolean;
  deadlineReminders: boolean;
  incompleteReminders: boolean;
  reminderTimingMinutes: number; // 5, 10, 15, 30
  deadlineReminderTiming: string; // "1 hour before", "1 day before", "2 days before"
  timeFormat: '12h' | '24h';
  firstDayOfWeek: 'monday' | 'sunday';
  askBeforeApplyingHolidaySchedule: boolean;
  theme: 'light' | 'dark' | 'system';
  defaultWorkDurationMinutes?: number;
  notificationsEnabled?: boolean;
  workingDays?: number[];
  holidayDates?: string[];
  // The application's configured timezone (IANA id, e.g. "Asia/Kolkata"),
  // authoritative for "today" - see TimeFlowContext's `appTimezone` and
  // lib/appDate.ts. Read-only: never sent in PUT /settings.
  appTimezone: string;
}

export interface Category {
  id: string;
  userId: string;
  name: string;
  color: string;
  icon?: string;
  createdAt: string;
}

export interface TimetablePatternItem {
  id: string;
  dayOfWeek: DayOfWeek; // 0 to 6
  title: string;
  startTime: string; // "09:00"
  endTime: string;   // "17:00"
  categoryId?: string; // absent from the API response when the item has no category (e.g. its category was deleted)
  description?: string;
  scheduleType?: ScheduleType;
  commitmentGroupId?: string;
}

export interface WeekdayPatternItemInput {
  id?: string;
  title: string;
  startTime: string; // "09:00"
  endTime: string;   // "17:00"
  categoryId?: string;
  description?: string;
  scheduleType?: ScheduleType;
  commitmentGroupId?: string;
}

export interface WeekdayPatternBatchDay {
  dayOfWeek: DayOfWeek;
  patternItems: WeekdayPatternItemInput[];
}

export interface WeekdayPatternBatchRequest {
  month: string; // "YYYY-MM"
  patterns: WeekdayPatternBatchDay[];
}

export interface TimetableEntry {
  id: string;
  dayOfWeek: DayOfWeek; // 0 to 6
  date?: string; // "YYYY-MM-DD" specific date in month
  title: string;
  startTime: string; // "09:00"
  endTime: string;   // "17:00"
  categoryId?: string; // absent from the API response when the entry has no category (e.g. its category was deleted)
  description?: string;
  isOverride?: boolean;
  isHolidayEntry?: boolean;
  scheduleType?: ScheduleType;
  status?: PersonalActivityStatus;
  startedAt?: string;
  completedAt?: string;
  executionTiming?: 'on_time' | 'delayed';
  patternItemId?: string;
  commitmentGroupId?: string;
  taskId?: string;
  learningAreaId?: string;
  learningAreaTitle?: string;
  roadmapTopicId?: string;
  roadmapTopicTitle?: string;
}

export interface Timetable {
  id: string;
  userId: string;
  month: string; // "YYYY-MM" e.g. "2026-09"
  type: 'normal' | 'holiday';
  entries: TimetableEntry[];
  initialSetupCompleted?: boolean;
  overriddenDates?: string[]; // list of "YYYY-MM-DD" dates that have custom date overrides
  weekdayPatterns?: Record<number, TimetablePatternItem[]>; // 0 to 6
  updatedAt: string;
}

export interface AvailableTimeSlots {
  date: string;
  occupiedSlots: {
    title: string;
    startTime: string;
    endTime: string;
    type: 'timetable' | 'task';
    categoryId?: string;
  }[];
  freeSlots: {
    startTime: string;
    endTime: string;
    durationMinutes: number;
    label: string;
  }[];
  totalOccupiedMinutes: number;
  totalFreeMinutes: number;
}

export interface HolidaySchedule {
  id: string;
  userId: string;
  title: string;
  entries: {
    id: string;
    title: string;
    startTime: string;
    endTime: string;
    categoryId?: string; // absent from the API response when the entry has no category (e.g. its category was deleted)
    description?: string;
    scheduleType?: ScheduleType;
    commitmentGroupId?: string;
  }[];
  updatedAt: string;
}

export interface HolidayEntryStatus {
  id: string;
  holidayEntryId: string;
  date: string; // "YYYY-MM-DD"
  status: PersonalActivityStatus;
  startedAt?: string;
  completedAt?: string;
  executionTiming?: 'on_time' | 'delayed';
  updatedAt: string;
}

export interface UpdateHolidayEntryStatusResponse {
  holidayEntryId: string;
  date: string; // "YYYY-MM-DD"
  status: PersonalActivityStatus;
  startedAt?: string;
  completedAt?: string;
  executionTiming?: 'on_time' | 'delayed';
  updatedAt: string;
}

export interface CommitmentGroupSegment {
  title: string;
  startTime: string; // "HH:mm"
  endTime: string;   // "HH:mm"
  categoryId?: string;
  description?: string;
}

export interface CreateCommitmentGroupRequest {
  month: string; // "YYYY-MM"
  date: string;  // "YYYY-MM-DD"
  segments: CommitmentGroupSegment[];
}

export interface UpdateCommitmentGroupRequest {
  month: string; // "YYYY-MM"
  date: string;  // "YYYY-MM-DD"
  segments: CommitmentGroupSegment[];
}

export interface CommitmentGroupResponse {
  commitmentGroupId: string;
  entries: TimetableEntry[];
}

export interface DeleteCommitmentGroupResponse {
  success: boolean;
  deletedCount: number;
}

export interface HolidayOverride {
  date: string; // "YYYY-MM-DD"
  useHolidaySchedule: boolean;
  promptAnswered: boolean;
}

export interface Task {
  id: string;
  userId: string;
  title: string;
  description?: string;
  date: string; // "YYYY-MM-DD"
  time?: string; // "HH:mm"
  priority: Priority;
  categoryId?: string; // absent from the API response when the task has no category (e.g. its category was deleted)
  estimatedTimeMinutes: number;
  deadline?: string; // "YYYY-MM-DD" or "YYYY-MM-DD HH:mm"
  status: TaskStatus;
  completedAt?: string;
  roadmapTopicId?: string;
  learningAreaId?: string;
  createdAt: string;
}

export interface TimeRecord {
  id: string;
  userId: string;
  title: string;
  taskId?: string;
  timetableEntryId?: string;
  learningAreaId?: string;
  learningAreaTitle?: string;
  roadmapTopicId?: string;
  roadmapTopicTitle?: string;
  categoryId?: string; // absent from the API response when the record has no category (e.g. its category was deleted)
  plannedMinutes: number;
  actualMinutes: number;
  startTime: string; // ISO string
  endTime: string;   // ISO string
  date: string;      // "YYYY-MM-DD"
  notes?: string;
  createdAt: string;
}

export interface ActiveTimer {
  id: string;
  title: string;
  taskId?: string;
  timetableEntryId?: string;
  learningAreaId?: string;
  learningAreaTitle?: string;
  roadmapTopicId?: string;
  roadmapTopicTitle?: string;
  categoryId?: string; // absent from the API response when the timer has no category (e.g. its category was deleted)
  plannedMinutes: number;
  startTime: string; // ISO string
  isPaused?: boolean;
  pausedAt?: string | null;
  accumulatedPausedSeconds?: number;
}

export type TopicStatus = 'pending' | 'in_progress' | 'completed';

export interface RoadmapTopic {
  id: string;
  roadmapId: string;
  userId: string;
  title: string;
  month: string; // "YYYY-MM"
  status: TopicStatus;
  completedAt?: string;
  originalMonth: string; // Tracking shifts across months
  orderIndex: number;
  notes?: string;
  estimatedHours?: number;
  actualHoursSpent?: number;
  progressPercentage?: number;
  transferredFromMonth?: string;
  categoryId?: string;
  prerequisiteTopicId?: string;
  prerequisiteTitle?: string;
  prerequisiteStatus?: TopicStatus;
}

export interface Roadmap {
  id: string;
  userId: string;
  title: string;
  description?: string;
  learningAreaId?: string;
  month?: string;
  topics: RoadmapTopic[];
  createdAt: string;
}

export interface LearningArea {
  id: string;
  userId: string;
  title: string;
  description?: string;
  categoryId?: string;
  goal?: string;
  status: 'active' | 'completed' | 'paused';
  type: LearningType;
  targetCompletionDate?: string;
  progressPercentage: number;
  totalHoursSpent?: number;
  trackedMinutes?: number;
  createdAt: string;
}

export interface ReminderNotification {
  id: string;
  type: 'timetable' | 'task' | 'deadline' | 'incomplete';
  title: string;
  message: string;
  time: string;
  isRead: boolean;
}

export type NotificationCategory =
  | 'TASK'
  | 'TIMETABLE'
  | 'TRACKING'
  | 'ROADMAP'
  | 'LEARNING'
  | 'DAILY'
  | 'SYSTEM'
  | 'AI'
  | 'CUSTOM';
export type NotificationPriority = 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT';

export type NotificationActionId =
  | 'complete_task'
  | 'view_task'
  | 'start_now'
  | 'remind_later'
  | 'snooze'
  | 'dismiss'
  | 'view_roadmap'
  | 'start_learning'
  | 'open_dashboard'
  | 'open_tracking';

export interface NotificationAction {
  id: NotificationActionId;
  label: string;
  variant?: 'primary' | 'secondary' | 'ghost';
}

export interface AppNotification {
  id: string;
  userId: string;
  title: string;
  message: string;
  category: NotificationCategory;
  priority: NotificationPriority;
  read: boolean;
  readAt?: string;
  referenceType?: 'task' | 'timetable' | 'tracking' | 'roadmap' | 'learning' | 'custom_reminder' | 'dashboard' | 'ai';
  referenceId?: string;
  createdAt: string;
  dedupKey?: string;
  snoozedUntil?: string;
  dismissed?: boolean;
  source?: 'server' | 'smart';
  actions?: NotificationAction[];
  metadata?: Record<string, unknown>;
}

export interface NotificationPageResponse {
  items: AppNotification[];
  totalElements: number;
  totalPages: number;
  currentPage: number;
  pageSize: number;
  unreadCount: number;
}

export interface NotificationPreference {
  userId: string;
  allEnabled?: boolean;
  inAppEnabled: boolean;
  emailEnabled: boolean;
  pushEnabled: boolean;
  taskReminders: boolean;
  deadlineReminders: boolean;
  overdueReminders: boolean;
  timetableReminders: boolean;
  trackingReminders?: boolean;
  roadmapReminders: boolean;
  learningReminders?: boolean;
  dailyDigestEnabled: boolean;
  dailyDigestTime: string;
  customRemindersEnabled: boolean;
  systemNotifications?: boolean;
  aiReminders?: boolean;
  reminderLeadTimeMinutes: number;
  reminderTimings?: number[]; // e.g. [0, 5, 10, 15, 30]
  quietHoursEnabled?: boolean;
  quietHoursStart?: string; // "HH:mm"
  quietHoursEnd?: string;   // "HH:mm"
  soundEnabled?: boolean;
  vibrationEnabled?: boolean;
  snoozeMinutes?: number;
  escalationEnabled?: boolean;
  historyRetentionDays?: number;
  timezone: string;
  updatedAt: string;
}

export interface CustomReminder {
  id: string;
  userId: string;
  title: string;
  description?: string;
  remindAt: string;
  repeatOption: 'NONE' | 'DAILY' | 'WEEKLY' | 'MONTHLY';
  active: boolean;
  deliveryPreference: 'IN_APP' | 'EMAIL' | 'BOTH' | 'PUSH';
  createdAt: string;
  updatedAt: string;
}

export interface DashboardData {
  currentDate: string; // "YYYY-MM-DD"
  currentTime: string; // "HH:mm"
  currentActivity: {
    type: 'timetable' | 'task' | 'free';
    title: string;
    timeRange: string;
    category?: Category;
    isHolidaySchedule?: boolean;
    isHolidayEntry?: boolean;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    scheduleType?: ScheduleType;
    status?: PersonalActivityStatus;
    remainingMinutes?: number;
  } | null;
  todaySchedule: (TimetableEntry & { category?: Category })[];
  isHolidayToday: boolean;
  holidayPromptNeededForTomorrow?: {
    date: string;
    alreadyAnswered: boolean;
  } | null;
  monthRolloverPromptNeeded?: {
    currentMonth: string;
    nextMonth: string;
  } | null;
  todayTasks: Task[];
  completedTasksCount: number;
  totalTasksCount: number;
  tasksDueTodayCount?: number;
  overdueTasksCount?: number;
  completionPercentage: number; // dynamic: completed / total * 100
  plannedTimeMinutes: number;
  actualTimeMinutes: number;
  plannedVsActualRatio: number;
  todayRecords?: {
    id: string;
    title: string;
    startTime: string;
    endTime: string;
    actualMinutes: number;
    categoryId?: string;
  }[];
  timeSpentByCategory: {
    category: Category;
    minutes: number;
  }[];
  weeklyProductivity: {
    dayName: string;
    date: string;
    productiveHours: number;
    tasksCompleted: number;
    isProductive: boolean;
  }[];
  monthlyProductivity: {
    month: string;
    totalHours: number;
    completedTasks: number;
    completionPercentage: number;
  };
  roadmapProgress: {
    roadmapTitle: string;
    totalTopics: number;
    completedTopics: number;
    percentage: number;
  }[];
  consistency: {
    productiveDaysThisWeek: number;
    totalDaysTracked: number;
    currentStreak: number;
    days: {
      dayName: string;
      date: string;
      isProductive: boolean;
    }[];
  };
  scheduleStreak?: ScheduleStreakStats;
}

export type TimeSourceKey = 'learning' | 'roadmap' | 'task' | 'timetable' | 'general';

export type TimeBySource = Record<TimeSourceKey, { minutes: number; hours: number }>;

export interface SchedulePerformanceStats {
  totalPersonalActivities: number;
  completedActivities: number;
  delayedActivities: number;
  notDoneActivities: number;
  pendingActivities: number;
  onTimeCompletedActivities?: number;
  delayedStartActivities?: number;
  adherencePercentage: number;
  completionPercentage: number;
  plannedPersonalMinutes: number;
  plannedPersonalHours: number;
}

export interface TaskPerformanceStats {
  totalTasks: number;
  completedTasks: number;
  pendingTasks: number;
  inProgressTasks: number;
  overdueTasks: number;
  completionPercentage: number;
}

export interface ConsistencyStats {
  score: number;
  activeDays: number;
  evaluatedDays: number;
  description: string;
}

export interface ScheduleLinkedWorkActivity {
  timeRecordId: string;
  title: string;
  sourceType: 'task' | 'roadmap' | 'learning';
  minutes: number;
  hours: number;
  status?: string | null;
  date?: string | null;
}

export interface ScheduleLinkedWorkGroup {
  timetableEntryId: string;
  scheduleTitle: string;
  scheduleDate?: string | null;
  startTime?: string | null;
  endTime?: string | null;
  totalMinutes: number;
  totalHours: number;
  activities: ScheduleLinkedWorkActivity[];
}

export interface ScheduleLinkedWorkStats {
  totalMinutes: number;
  totalHours: number;
  sessionCount: number;
  byType: {
    task: { minutes: number; hours: number; count: number };
    roadmap: { minutes: number; hours: number; count: number };
    learning: { minutes: number; hours: number; count: number };
  };
  bySchedule: ScheduleLinkedWorkGroup[];
}

export interface ScheduleStreakDay {
  date: string;
  dayName: string;
  totalPersonal: number;
  completedPersonal: number;
  completionPercentage: number;
  hasEligibleActivities: boolean;
  isSuccessful: boolean;
  isTodayInProgress?: boolean;
  isFuture?: boolean;
}

export interface ScheduleStreakStats {
  currentStreak: number;
  longestStreak: number;
  totalSuccessfulDays: number;
  todayCompletionPercentage: number;
  todayTotalPersonal: number;
  todayCompletedPersonal: number;
  thresholdPercentage: number;
  weeklyHistory: ScheduleStreakDay[];
  thirtyDayHistory?: ScheduleStreakDay[];
}

export interface PeriodComparisonMetric {
  current: number;
  previous: number;
  absoluteChange?: number | null;
  percentageChange?: number | null;
  direction: 'up' | 'down' | 'neutral' | 'unavailable';
  available: boolean;
  hasCurrentData: boolean;
  hasPreviousData: boolean;
  unit: string;
}

export interface PeriodComparisonStats {
  periodType: 'week' | 'month';
  currentPeriod: { startDate: string; endDate: string };
  previousPeriod: { startDate: string; endDate: string };
  scheduleAdherence: PeriodComparisonMetric;
  actualTrackedHours: PeriodComparisonMetric;
  taskCompletion: PeriodComparisonMetric;
}

export interface PlannedTimeDiagnosticBucket {
  key: string;
  label: string;
  color?: string;
  activityCount: number;
  plannedMinutes: number;
  missedCount: number;
  missedPlannedMinutes: number;
  delayedStartCount: number;
}

export interface PlannedTimeDiagnosticsStats {
  totalPersonalActivities: number;
  totalPlannedMinutes: number;
  missedActivities: number;
  missedPlannedMinutes: number;
  delayedStartActivities: number;
  byCategory: PlannedTimeDiagnosticBucket[];
  byTimeOfDay: PlannedTimeDiagnosticBucket[];
}

export interface DailyAnalytics {
  date: string;
  timeSpentMinutes: number;
  tasksCompleted: number;
  totalTasks: number;
  completionPercentage: number;
  plannedMinutes: number;
  actualMinutes: number;
  mostProductiveDay?: string;
  consistencyScore: number;
  consistency?: ConsistencyStats;
  schedulePerformance?: SchedulePerformanceStats;
  taskPerformance?: TaskPerformanceStats;
  scheduleLinkedWork?: ScheduleLinkedWorkStats;
  scheduleStreak?: ScheduleStreakStats;
  plannedTimeDiagnostics?: PlannedTimeDiagnosticsStats;
  categoryDistribution: {
    name: string;
    color: string;
    minutes: number;
  }[];
  timeBySource?: TimeBySource;
}

export interface WeeklyAnalytics {
  weekLabel: string;
  totalHours: number;
  tasksCompleted: number;
  totalTasks: number;
  plannedMinutes: number;
  actualMinutes: number;
  plannedHours: number;
  actualHours: number;
  scheduleCompletionRate: number;
  productiveDaysCount: number;
  consistencyScore: number;
  consistency?: ConsistencyStats;
  schedulePerformance?: SchedulePerformanceStats;
  taskPerformance?: TaskPerformanceStats;
  scheduleLinkedWork?: ScheduleLinkedWorkStats;
  scheduleStreak?: ScheduleStreakStats;
  periodComparison?: PeriodComparisonStats;
  plannedTimeDiagnostics?: PlannedTimeDiagnosticsStats;
  mostProductiveDay?: string;
  categoryDistribution: {
    name: string;
    color: string;
    minutes: number;
  }[];
  timeBySource?: TimeBySource;
  dailyData: {
    day: string;
    date: string;
    plannedMinutes: number;
    actualMinutes: number;
    plannedHours: number;
    actualHours: number;
    tasksDone: number;
    isProductive: boolean;
  }[];
}

export interface MonthlyAnalytics {
  month: string;
  totalProductiveHours: number;
  completedTasks: number;
  totalTasks: number;
  completionPercentage: number;
  timeByCategory: {
    name: string;
    color: string;
    hours: number;
    minutes: number;
  }[];
  timeBySource?: TimeBySource;
  trendDays: {
    date: string;
    hours: number;
    plannedHours: number;
    plannedMinutes: number;
    actualMinutes: number;
    tasksDone: number;
  }[];
  mostProductiveDays: {
    date: string;
    dayName: string;
    hours: number;
    actualMinutes?: number;
  }[];
  mostProductiveDay?: string;
  plannedMinutes: number;
  actualMinutes: number;
  plannedHours: number;
  actualHours: number;
  consistencyScore: number;
  consistency?: ConsistencyStats;
  schedulePerformance?: SchedulePerformanceStats;
  taskPerformance?: TaskPerformanceStats;
  scheduleLinkedWork?: ScheduleLinkedWorkStats;
  scheduleStreak?: ScheduleStreakStats;
  periodComparison?: PeriodComparisonStats;
  plannedTimeDiagnostics?: PlannedTimeDiagnosticsStats;
  scheduleFollowingPerformance: number;
}

export type LearningType = 'course' | 'certification' | 'project' | 'skill' | 'book';

export interface LearningItem {
  id: string;
  userId: string;
  title: string;
  type: LearningType;
  categoryId?: string;
  goal?: string;
  status: 'planned' | 'in_progress' | 'completed' | 'paused';
  targetCompletionDate?: string;
  progressPercentage: number;
  totalHoursSpent?: number;
  trackedMinutes?: number;
  notes?: string;
  createdAt: string;
}

export interface RangeAnalytics {
  startDate: string;
  endDate: string;
  dayCount: number;
  timezone: string;
  plannedMinutes: number;
  actualMinutes: number;
  plannedHours: number;
  actualHours: number;
  tasksCompleted: number;
  totalTasks: number;
  completionPercentage: number;
  consistencyScore: number;
  consistency?: ConsistencyStats;
  schedulePerformance?: SchedulePerformanceStats;
  taskPerformance?: TaskPerformanceStats;
  scheduleLinkedWork?: ScheduleLinkedWorkStats;
  scheduleStreak?: ScheduleStreakStats;
  plannedTimeDiagnostics?: PlannedTimeDiagnosticsStats;
  mostProductiveDay?: string;
  categoryDistribution: {
    name: string;
    color: string;
    minutes: number;
  }[];
  timeBySource?: TimeBySource;
  dailyData: {
    day: string;
    date: string;
    plannedMinutes: number;
    actualMinutes: number;
    plannedHours: number;
    actualHours: number;
    tasksDone: number;
    isProductive: boolean;
  }[];
}

export interface ProductivityAnalytics {
  timeframe: 'today' | 'week' | 'month' | 'custom';
  range?: {
    startDate: string;
    endDate: string;
    dayCount?: number;
  };
  summary: {
    taskCompletionRate: number;
    completedTasks: number;
    totalTasks: number;
    totalPlannedMinutes: number;
    totalActualMinutes: number;
    plannedVsActualRatio: number;
    mostProductiveDay?: string;
    consistencyScore: number;
  };
  schedulePerformance: SchedulePerformanceStats;
  taskPerformance: TaskPerformanceStats;
  consistency: ConsistencyStats;
  scheduleLinkedWork: ScheduleLinkedWorkStats;
  scheduleStreak: ScheduleStreakStats;
  periodComparison?: PeriodComparisonStats;
  plannedTimeDiagnostics?: PlannedTimeDiagnosticsStats;
  dailyComparison: {
    dayName: string;
    date: string;
    plannedMinutes: number;
    actualMinutes: number;
    isProductive: boolean;
  }[];
  categoryDistribution: {
    categoryName: string;
    minutes: number;
    percentage: number;
    color: string;
  }[];
  timeBySource?: TimeBySource;
  insights: string[];
}

export type FeedbackCategory =
  | 'BUG_REPORT'
  | 'FEATURE_REQUEST'
  | 'GENERAL_FEEDBACK'
  | 'UI_UX_SUGGESTION'
  | 'ACCOUNT_PROBLEM'
  | 'OTHER';

export type FeedbackStatus =
  | 'NEW'
  | 'UNDER_REVIEW'
  | 'IN_PROGRESS'
  | 'RESOLVED'
  | 'REJECTED';

export interface FeedbackItem {
  id: string;
  category: FeedbackCategory;
  subject: string;
  description: string;
  status: FeedbackStatus;
  userEmail?: string;
  userName?: string;
  attachmentName?: string;
  attachmentSize?: number;
  attachmentType?: string;
  adminNotes?: string;
  createdAt: string;
  updatedAt: string;
}

export interface FeedbackStats {
  total: number;
  new: number;
  underReview: number;
  inProgress: number;
  resolved: number;
  rejected: number;
}

export interface DataExportHolidayEntryStatus {
  id: string;
  holidayEntryId: string;
  holidayDate: string; // "YYYY-MM-DD"
  status: PersonalActivityStatus;
  updatedAt: string;
}

export interface DataExportPayload {
  exportedAt: string;
  user: User;
  categories: Category[];
  tasks: Task[];
  timeRecords: TimeRecord[];
  timetableMonths: Array<{
    id: string;
    month: string;
    type: 'normal' | 'holiday';
    initialSetupCompleted?: boolean;
    weekdayPatterns?: Record<string, WeekdayPatternItemInput[]>;
    entries: TimetableEntry[];
    updatedAt: string;
  }>;
  holidaySchedule?: HolidaySchedule | null;
  holidayEntryStatuses?: DataExportHolidayEntryStatus[];
  holidayOverrides: HolidayOverride[];
  roadmaps: Roadmap[];
  monthlyRoadmapSelections?: Array<{ month: string; roadmapId: string }>;
  learningAreas: LearningArea[];
}

