import React, { lazy, Suspense, useEffect } from 'react';
import { Clock } from 'lucide-react';
import { AuthProvider, useAuth } from './context/AuthContext.js';
import { TimeFlowProvider, useTimeFlow } from './context/TimeFlowContext.js';
import { Navbar } from './components/layout/Navbar.js';
import { Sidebar } from './components/layout/Sidebar.js';
import { MobileBottomNav } from './components/layout/MobileBottomNav.js';
import { AuthPage } from './components/auth/AuthPage.js';
import { navLabel } from './components/layout/navigation.js';
import { ConfirmProvider, LoadingState, Spinner, ToastRegion } from './components/ui/index.js';
import { TooltipProvider } from '@/src/components/shadcn/tooltip';

// Main Views — lazy-loaded per tab. Only one view is ever visible at a time
// (see renderActiveView below), so each view's code, and any library only it
// needs (e.g. AnalyticsView's charting library), is fetched on demand instead
// of being bundled into the initial JS payload.
const DashboardView = lazy(() =>
  import('./components/dashboard/DashboardView.js').then((m) => ({ default: m.DashboardView })),
);
const TimetableView = lazy(() =>
  import('./components/timetable/TimetableView.js').then((m) => ({ default: m.TimetableView })),
);
const TasksView = lazy(() =>
  import('./components/tasks/TasksView.js').then((m) => ({ default: m.TasksView })),
);
const TrackingView = lazy(() =>
  import('./components/tracking/TrackingView.js').then((m) => ({ default: m.TrackingView })),
);
const RoadmapView = lazy(() =>
  import('./components/roadmap/RoadmapView.js').then((m) => ({ default: m.RoadmapView })),
);
const LearningView = lazy(() =>
  import('./components/learning/LearningView.js').then((m) => ({ default: m.LearningView })),
);
const AnalyticsView = lazy(() =>
  import('./components/analytics/AnalyticsView.js').then((m) => ({ default: m.AnalyticsView })),
);
const ProfileView = lazy(() =>
  import('./components/profile/ProfileView.js').then((m) => ({ default: m.ProfileView })),
);
const SettingsView = lazy(() =>
  import('./components/settings/SettingsView.js').then((m) => ({ default: m.SettingsView })),
);

// Global Modals — kept as regular (non-lazy) imports. They're reachable from
// many places in the shell (sidebar quick-add, navbar, etc.), are small
// relative to the views/libraries above, and don't pull in any heavy
// third-party dependency, so splitting them would add Suspense overhead
// without a meaningful bundle-size win.
import { AddTaskModal } from './components/modals/AddTaskModal.js';
import { AddActivityModal } from './components/modals/AddActivityModal.js';
import { CategoriesModal } from './components/categories/CategoriesModal.js';
import { FeedbackModal } from './components/modals/FeedbackModal.js';
import { NotificationCenter } from './components/notifications/NotificationCenter.js';
import { FloatingTimerBubble } from './components/layout/FloatingTimerBubble.js';

// Lightweight fallback shown while a lazily-loaded view's chunk is fetched.
// Intentionally small/inline (not the full-page splash used during auth
// loading below) since this only appears on tab switches, typically for a
// single frame on a warm cache and briefly on the very first visit to a tab.
const ViewLoadingFallback: React.FC = () => <LoadingState label="Loading…" className="py-24" />;

const MainLayout: React.FC = () => {
  const { user, loading } = useAuth();
  const {
    activeTab,
    isAddTaskOpen,
    setIsAddTaskOpen,
    taskModalInitialDate,
    taskModalInitialTime,
    taskModalDraft,
    clearTaskModalDraft,
    isAddActivityOpen,
    setIsAddActivityOpen,
    activityModalDraft,
    clearActivityModalDraft,
    isCategoriesModalOpen,
    setIsCategoriesModalOpen,
    isFeedbackModalOpen,
    setIsFeedbackModalOpen,
    isNotificationsOpen,
    setIsNotificationsOpen,
    activeTimer,
    toastMessage,
    dismissToast,
  } = useTimeFlow();

  const pageLabel = navLabel(activeTab);

  // A single-page app never reloads, so the browser tab title is how a person (and a screen reader) learns which
  // page they are on; the visually hidden status line below announces the change.
  useEffect(() => {
    if (loading) return;
    document.title = user ? `${pageLabel} · TimeFlow` : 'Sign in · TimeFlow';
  }, [user, loading, pageLabel]);

  if (loading) {
    return (
      <div role="status" aria-busy="true" className="flex min-h-dvh flex-col items-center justify-center gap-4 bg-canvas">
        <span aria-hidden="true" className="flex h-12 w-12 items-center justify-center rounded-dialog bg-brand-600 text-white shadow-pop">
          <Clock className="h-6 w-6" />
        </span>
        <p className="flex items-center gap-2 text-sm font-medium text-ink-muted">
          <Spinner size="sm" className="text-brand-600" />
          Loading TimeFlow…
        </p>
      </div>
    );
  }

  if (!user) {
    return <AuthPage />;
  }

  const renderActiveView = () => {
    switch (activeTab) {
      case 'dashboard':
        return <DashboardView />;
      case 'timetable':
        return <TimetableView />;
      case 'tasks':
        return <TasksView />;
      case 'tracking':
        return <TrackingView />;
      case 'roadmap':
        return <RoadmapView />;
      case 'learning':
        return <LearningView />;
      case 'analytics':
        return <AnalyticsView />;
      case 'profile':
        return <ProfileView />;
      case 'settings':
        return <SettingsView />;
      default:
        return <DashboardView />;
    }
  };

  return (
    <div className="flex min-h-dvh bg-canvas">
      <a
        href="#main-content"
        onClick={e => {
          e.preventDefault();
          document.getElementById('main-content')?.focus();
        }}
        className="sr-only focus:not-sr-only focus:fixed focus:left-4 focus:top-4 focus:z-[70] focus:rounded-control focus:bg-brand-700 focus:px-4 focus:py-2.5 focus:text-sm focus:font-semibold focus:text-white focus:shadow-pop"
      >
        Skip to main content
      </a>

      {/* Persistent Left Sidebar */}
      <Sidebar />

      {/* Main Content Column */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Top Navigation */}
        <Navbar />

        {/* Workspace */}
        <main
          id="main-content"
          tabIndex={-1}
          className={
            activeTimer
              ? 'min-w-0 flex-1 pb-[calc(9.5rem+env(safe-area-inset-bottom))] focus:outline-none lg:pb-24'
              : 'min-w-0 flex-1 pb-[calc(4.5rem+env(safe-area-inset-bottom))] focus:outline-none lg:pb-0'
          }
        >
          <div className="mx-auto w-full max-w-7xl px-4 py-5 sm:px-6 sm:py-7 lg:px-8">
            <p role="status" className="sr-only">
              {pageLabel} page
            </p>
            <div key={activeTab} className="animate-fade-in">
              <Suspense fallback={<ViewLoadingFallback />}>{renderActiveView()}</Suspense>
            </div>
          </div>
        </main>
      </div>

      {/* Global Modals */}
      <AddTaskModal
        isOpen={isAddTaskOpen}
        onClose={() => {
          setIsAddTaskOpen(false);
          clearTaskModalDraft();
        }}
        initialDate={taskModalInitialDate}
        initialTime={taskModalInitialTime}
        draft={taskModalDraft}
      />

      <AddActivityModal
        isOpen={isAddActivityOpen}
        onClose={() => {
          setIsAddActivityOpen(false);
          clearActivityModalDraft();
        }}
        initialDate={activityModalDraft?.initialDate}
        initialStartTime={activityModalDraft?.initialStartTime}
        initialEndTime={activityModalDraft?.initialEndTime}
        initialScheduleType={activityModalDraft?.initialScheduleType}
        initialTitle={activityModalDraft?.title}
        initialCategoryId={activityModalDraft?.categoryId}
        initialLearningAreaId={activityModalDraft?.learningAreaId}
        initialRoadmapTopicId={activityModalDraft?.roadmapTopicId}
      />

      <CategoriesModal
        isOpen={isCategoriesModalOpen}
        onClose={() => setIsCategoriesModalOpen(false)}
      />

      {isFeedbackModalOpen && (
        <FeedbackModal
          isOpen={isFeedbackModalOpen}
          onClose={() => setIsFeedbackModalOpen(false)}
        />
      )}

      {/* Phase 6: In-App Notification Center */}
      <NotificationCenter
        isOpen={isNotificationsOpen}
        onClose={() => setIsNotificationsOpen(false)}
      />

      {/* Global Floating Timer Bubble (mounted at app root) */}
      <FloatingTimerBubble />

      {/* Mobile Bottom Navigation */}
      <MobileBottomNav />

      {/* Toast notifications (live regions) */}
      <ToastRegion toast={toastMessage} onDismiss={dismissToast} />
    </div>
  );
};

export default function App() {
  return (
    <AuthProvider>
      <TimeFlowProvider>
        <ConfirmProvider>
          <TooltipProvider delayDuration={300}>
            <MainLayout />
          </TooltipProvider>
        </ConfirmProvider>
      </TimeFlowProvider>
    </AuthProvider>
  );
}
