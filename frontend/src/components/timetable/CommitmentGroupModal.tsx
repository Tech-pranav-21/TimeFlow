import React, { useEffect, useState } from 'react';
import { Calendar, Plus, Scissors, Trash2 } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { formatYearMonth, validateCommitmentGroupRequest } from '../../lib/dailySchedule.js';
import { formatHhMm, parseHhMm } from '../../lib/timetableTasks.js';
import type { Category, CommitmentGroupSegment, TimetableEntry } from '../../types.js';
import { Alert, Button, Dialog, Field, IconButton, Input, Select } from '../ui/index.js';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  month: string;
  date: string;
  categories: Category[];
  groupId?: string | null;
  initialEntries?: TimetableEntry[];
  onSaved: () => void;
}

function defaultSegment(categories: Category[]): CommitmentGroupSegment {
  return {
    title: '',
    startTime: '09:00',
    endTime: '17:00',
    categoryId: categories[0]?.id || '',
    description: '',
  };
}

export const CommitmentGroupModal: React.FC<Props> = ({
  isOpen,
  onClose,
  month,
  date,
  categories,
  groupId,
  initialEntries,
  onSaved,
}) => {
  const { showToast } = useTimeFlow();
  const isEditing = Boolean(groupId && initialEntries && initialEntries.length > 0);
  const [segments, setSegments] = useState<CommitmentGroupSegment[]>([]);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!isOpen) return;
    if (isEditing && initialEntries) {
      setSegments(
        initialEntries
          .slice()
          .sort((a, b) => a.startTime.localeCompare(b.startTime))
          .map(e => ({
            title: e.title,
            startTime: e.startTime,
            endTime: e.endTime,
            categoryId: e.categoryId || categories[0]?.id || '',
            description: e.description || '',
          }))
      );
    } else {
      setSegments([defaultSegment(categories)]);
    }
  }, [isOpen, isEditing, initialEntries, categories]);

  if (!isOpen) return null;

  const updateSegment = (index: number, patch: Partial<CommitmentGroupSegment>) => {
    setSegments(prev => prev.map((seg, i) => (i === index ? { ...seg, ...patch } : seg)));
  };

  const addSegment = () => {
    const last = segments[segments.length - 1];
    const lastEnd = last ? parseHhMm(last.endTime) : null;
    const nextStart = lastEnd !== null ? formatHhMm(Math.min(22 * 60, lastEnd + 60)) : '09:00';
    const nextEnd = lastEnd !== null ? formatHhMm(Math.min(23 * 60, lastEnd + 120)) : '11:00';
    setSegments(prev => [
      ...prev,
      {
        title: last?.title || '',
        startTime: nextStart,
        endTime: nextEnd,
        categoryId: last?.categoryId || categories[0]?.id || '',
        description: last?.description || '',
      },
    ]);
  };

  const splitSegmentForFreePeriod = (index: number) => {
    const seg = segments[index];
    if (!seg) return;
    const start = parseHhMm(seg.startTime);
    const end = parseHhMm(seg.endTime);
    if (start === null || end === null || end - start < 90) {
      showToast('Segment must be at least 90 minutes long to carve a free period.', 'info');
      return;
    }
    const mid = Math.floor((start + end) / 2);
    const gapStart = Math.max(start + 15, mid - 30);
    const gapEnd = Math.min(end - 15, mid + 30);
    if (gapEnd <= gapStart) return;

    setSegments(prev => [
      ...prev.slice(0, index),
      { ...seg, endTime: formatHhMm(gapStart) },
      { ...seg, startTime: formatHhMm(gapEnd) },
      ...prev.slice(index + 1),
    ]);
  };

  const removeSegment = (index: number) => {
    if (segments.length <= 1) return;
    setSegments(prev => prev.filter((_, i) => i !== index));
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const resolvedMonth = formatYearMonth(date) || month;
    const cleaned = segments.map(s => ({
      title: s.title.trim(),
      startTime: s.startTime,
      endTime: s.endTime,
      categoryId: s.categoryId || undefined,
      description: s.description?.trim() || undefined,
    }));

    const validationError = validateCommitmentGroupRequest({
      month: resolvedMonth,
      date,
      segments: cleaned,
    });
    if (validationError) {
      showToast(validationError, 'error');
      return;
    }

    setSaving(true);
    try {
      if (isEditing && groupId) {
        await api.updateCommitmentGroup(groupId, {
          month: resolvedMonth,
          date,
          segments: cleaned,
        });
        showToast('Updated fixed commitment segments', 'success');
      } else {
        await api.createCommitmentGroup({
          month: resolvedMonth,
          date,
          segments: cleaned,
        });
        showToast('Created fixed commitment group', 'success');
      }
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onSaved();
      onClose();
    } catch (err: any) {
      showToast(err.message || 'Failed to save fixed commitment group', 'error');
    } finally {
      setSaving(false);
    }
  };

  return (
    <Dialog
      open={isOpen}
      onClose={onClose}
      size="lg"
      icon={<Calendar />}
      title={isEditing ? 'Edit fixed commitment' : 'Add fixed commitment'}
      description={`Date: ${date}. Fixed commitments block only their active segments—gaps between segments remain free for tasks and learning.`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose} disabled={saving}>
            Cancel
          </Button>
          <Button type="submit" form="commitment-group-form" loading={saving}>
            {saving ? 'Saving…' : isEditing ? 'Save changes' : 'Create commitment'}
          </Button>
        </>
      }
    >
      <form id="commitment-group-form" onSubmit={handleSubmit} className="space-y-4">
        <Alert tone="info">
          Use multiple segments (for example 09:00–11:00 and 12:00–14:00) to leave internal free periods open.
        </Alert>

        <div className="space-y-3">
          {segments.map((seg, idx) => (
            <div key={idx} className="space-y-3 rounded-card border border-line bg-surface-sunken/50 p-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-xs font-semibold uppercase tracking-wide text-ink-muted">
                  Segment {idx + 1}
                </span>
                <div className="flex items-center gap-1.5">
                  <Button
                    type="button"
                    size="sm"
                    variant="subtle"
                    leadingIcon={<Scissors aria-hidden="true" className="h-3.5 w-3.5" />}
                    onClick={() => splitSegmentForFreePeriod(idx)}
                    className="min-h-11 sm:min-h-0"
                  >
                    Carve free gap
                  </Button>
                  {segments.length > 1 && (
                    <IconButton
                      label={`Remove segment ${idx + 1}`}
                      size="sm"
                      variant="ghost-danger"
                      icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                      onClick={() => removeSegment(idx)}
                      className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                    />
                  )}
                </div>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <Field label="Title" required>
                  <Input
                    value={seg.title}
                    onChange={e => updateSegment(idx, { title: e.target.value })}
                    placeholder="e.g. College, Office, Class"
                    required
                  />
                </Field>
                <Field label="Category">
                  <Select
                    value={seg.categoryId || ''}
                    onChange={e => updateSegment(idx, { categoryId: e.target.value })}
                  >
                    <option value="">No category</option>
                    {categories.map(c => (
                      <option key={c.id} value={c.id}>
                        {c.name}
                      </option>
                    ))}
                  </Select>
                </Field>
                <Field label="Start time" required>
                  <Input
                    type="time"
                    value={seg.startTime}
                    onChange={e => updateSegment(idx, { startTime: e.target.value })}
                    required
                  />
                </Field>
                <Field label="End time" required>
                  <Input
                    type="time"
                    value={seg.endTime}
                    onChange={e => updateSegment(idx, { endTime: e.target.value })}
                    required
                  />
                </Field>
              </div>
            </div>
          ))}
        </div>

        <Button
          type="button"
          variant="secondary"
          size="sm"
          leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
          onClick={addSegment}
          className="min-h-11 sm:min-h-0"
        >
          Add another segment
        </Button>
      </form>
    </Dialog>
  );
};
