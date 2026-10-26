import React, { useState } from 'react';
import { Calendar, Copy, FilePlus2 } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr, monthStrOf } from '../../lib/appDate.js';
import { Button, ChoiceButton, Dialog, useConfirm } from '../ui/index.js';

interface Props {
  currentMonth: string;
  nextMonth: string;
  onClose: () => void;
  onResolved: () => void;
}

export const MonthRolloverModal: React.FC<Props> = ({
  currentMonth,
  nextMonth,
  onClose,
  onResolved,
}) => {
  const { showToast, appTimezone } = useTimeFlow();
  const confirm = useConfirm();
  const [loading, setLoading] = useState(false);

  // Same app-timezone convention already used elsewhere (TimetableView,
  // AddActivityModal) - this confirmation warning must agree with the
  // backend's own notion of "today", not the browser's own clock (Issue 24).
  const todayMonthStr = monthStrOf(appTodayStr(appTimezone));
  const isTodayInNextMonth = todayMonthStr === nextMonth;

  const handleDecision = async (action: 'continued' | 'new') => {
    // "new" never generates entries, so it can never touch today's timetable -
    // only "continued" (which copies the weekly pattern into nextMonth) can.
    if (action === 'continued' && isTodayInNextMonth) {
      const ok = await confirm({
        title: 'Today is included in this change',
        message: "This will update today's timetable along with the other dates in this month. Do you want to continue?",
        confirmLabel: 'Continue timetable',
      });
      if (!ok) return;
    }
    setLoading(true);
    try {
      await api.handleMonthRollover(currentMonth, nextMonth, action);
      showToast(
        action === 'continued'
          ? `Continued timetable from ${currentMonth} into ${nextMonth}!`
          : `Created fresh blank timetable for ${nextMonth}!`,
        'success'
      );
      onResolved();
    } catch (e: any) {
      showToast(e.message || 'Failed to handle timetable rollover', 'error');
    } finally {
      setLoading(false);
    }
  };

  return (
    <Dialog
      open
      onClose={onClose}
      size="md"
      icon={<Calendar />}
      title="Month-end timetable transition"
      description={
        <>
          The month of <strong className="font-semibold text-ink">{currentMonth}</strong> is ending. How would you like to prepare your timetable for{' '}
          <strong className="font-semibold text-brand-700">{nextMonth}</strong>?
        </>
      }
      footer={
        <Button variant="ghost" onClick={onClose} disabled={loading}>
          Decide later
        </Button>
      }
    >
      <div className="space-y-3" aria-busy={loading || undefined}>
        <ChoiceButton
          emphasis
          disabled={loading}
          icon={<Copy />}
          title="Continue same timetable"
          description={`Keep your weekly structure (lectures, work blocks, exercise) and copy it into ${nextMonth}.`}
          onClick={() => handleDecision('continued')}
        />
        <ChoiceButton
          disabled={loading}
          icon={<FilePlus2 />}
          title="Create new timetable"
          description="Start fresh with an empty schedule for the new month's requirements."
          onClick={() => handleDecision('new')}
        />
      </div>
    </Dialog>
  );
};
