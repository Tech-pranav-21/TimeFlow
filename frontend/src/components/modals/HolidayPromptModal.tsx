import React, { useState } from 'react';
import { Palmtree, Check, X } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { Button, ChoiceButton, Dialog } from '../ui/index.js';

interface Props {
  date: string;
  onClose: () => void;
  onResolved: () => void;
}

export const HolidayPromptModal: React.FC<Props> = ({ date, onClose, onResolved }) => {
  const { showToast } = useTimeFlow();
  const [loading, setLoading] = useState(false);

  const handleChoice = async (applyHoliday: boolean) => {
    setLoading(true);
    try {
      await api.setHolidayOverride(date, applyHoliday);
      showToast(
        applyHoliday
          ? `Holiday Schedule applied for ${date}!`
          : `Kept Normal Schedule for ${date}.`,
        'success'
      );
      onResolved();
    } catch (e: any) {
      showToast(e.message || 'Failed to update schedule preference', 'error');
    } finally {
      setLoading(false);
    }
  };

  return (
    <Dialog
      open
      onClose={onClose}
      size="md"
      icon={<Palmtree />}
      title="Holiday schedule override"
      description={
        <>
          Tomorrow (<strong className="font-semibold text-ink">{date}</strong>) is identified as a holiday or special day. Do you want to apply your custom Holiday Schedule instead of your
          normal timetable?
        </>
      }
      footer={
        <Button variant="ghost" onClick={onClose} disabled={loading}>
          Ask me later
        </Button>
      }
    >
      <div className="space-y-3" aria-busy={loading || undefined}>
        <ChoiceButton
          emphasis
          disabled={loading}
          icon={<Check />}
          title="Yes, apply holiday schedule"
          description="Switch to your relaxation or project plan for that day."
          onClick={() => handleChoice(true)}
        />
        <ChoiceButton disabled={loading} icon={<X />} title="No, keep normal schedule" description="Maintain your regular timetable." onClick={() => handleChoice(false)} />
      </div>
    </Dialog>
  );
};
