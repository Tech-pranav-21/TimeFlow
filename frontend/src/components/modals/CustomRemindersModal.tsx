import React, { useState, useEffect, useCallback } from 'react';
import {
  Bell,
  Calendar,
  Clock,
  Plus,
  Trash2,
  X,
  Mail,
  Repeat,
  CheckCircle2,
  AlertCircle
} from 'lucide-react';
import { api } from '../../api.js';
import type { CustomReminder } from '../../types.js';
import { Button, IconButton, Field, Select, Switch, Spinner, cn } from '../ui/index.js';

interface CustomRemindersModalProps {
  isOpen: boolean;
  onClose: () => void;
}

export const CustomRemindersModal: React.FC<CustomRemindersModalProps> = ({ isOpen, onClose }) => {
  const [reminders, setReminders] = useState<CustomReminder[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Form state
  const [isAdding, setIsAdding] = useState(false);
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [date, setDate] = useState(() => new Date().toISOString().split('T')[0]);
  const [time, setTime] = useState(() => {
    const d = new Date();
    d.setMinutes(d.getMinutes() + 30);
    return d.toTimeString().slice(0, 5);
  });
  const [repeatOption, setRepeatOption] = useState<'NONE' | 'DAILY' | 'WEEKLY' | 'MONTHLY'>('NONE');
  const [deliveryPreference, setDeliveryPreference] = useState<'IN_APP' | 'EMAIL' | 'BOTH' | 'PUSH'>('BOTH');

  const fetchReminders = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await api.listCustomReminders();
      setReminders(data || []);
    } catch (err: any) {
      setError(err?.message || 'Failed to load custom reminders');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (isOpen) {
      fetchReminders();
      setIsAdding(false);
    }
  }, [isOpen, fetchReminders]);

  const handleCreateReminder = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      setError('Title is required');
      return;
    }

    setSaving(true);
    setError(null);

    try {
      const remindAt = new Date(`${date}T${time}:00`).toISOString();
      const created = await api.createCustomReminder({
        title: title.trim(),
        description: description.trim() || undefined,
        remindAt,
        repeatOption,
        deliveryPreference,
      });

      setReminders(prev => [...prev, created]);
      setTitle('');
      setDescription('');
      setIsAdding(false);
    } catch (err: any) {
      setError(err?.message || 'Failed to create reminder');
    } finally {
      setSaving(false);
    }
  };

  const handleToggleActive = async (reminder: CustomReminder) => {
    try {
      const updated = await api.updateCustomReminder(reminder.id, { active: !reminder.active });
      setReminders(prev => prev.map(r => (r.id === reminder.id ? updated : r)));
    } catch (err: any) {
      setError(err?.message || 'Failed to update reminder');
    }
  };

  const handleDelete = async (id: string) => {
    try {
      await api.deleteCustomReminder(id);
      setReminders(prev => prev.filter(r => r.id !== id));
    } catch (err: any) {
      setError(err?.message || 'Failed to delete reminder');
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center overflow-y-auto bg-black/50 backdrop-blur-xs p-4 animate-fade-in">
      <div
        role="dialog"
        aria-label="Custom Reminders"
        className="w-full max-w-xl rounded-2xl border border-line bg-surface shadow-2xl overflow-hidden"
      >
        {/* Header */}
        <div className="flex items-center justify-between border-b border-line px-6 py-4 bg-surface">
          <div className="flex items-center gap-3">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-indigo-50 text-indigo-600 dark:bg-indigo-950/50 dark:text-indigo-400">
              <Clock className="h-5 w-5" />
            </span>
            <div>
              <h2 className="text-base font-bold text-ink">Custom Reminders</h2>
              <p className="text-xs text-ink-muted">Set personalized productivity alerts</p>
            </div>
          </div>
          <IconButton label="Close" size="sm" icon={<X className="h-4 w-4" />} onClick={onClose} />
        </div>

        {/* Body */}
        <div className="p-6 max-h-[75vh] overflow-y-auto">
          {error && (
            <div className="mb-4 flex items-center gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-800 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300">
              <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" />
              <span>{error}</span>
            </div>
          )}

          {!isAdding ? (
            <div>
              <div className="flex items-center justify-between mb-4">
                <span className="text-xs font-semibold text-ink-muted uppercase tracking-wider">
                  Scheduled Reminders ({reminders.length})
                </span>
                <Button size="sm" icon={<Plus className="h-3.5 w-3.5" />} onClick={() => setIsAdding(true)}>
                  Create Reminder
                </Button>
              </div>

              {loading ? (
                <div className="py-12 flex flex-col items-center justify-center gap-3 text-ink-muted">
                  <Spinner size="md" />
                  <span className="text-xs">Loading reminders...</span>
                </div>
              ) : reminders.length === 0 ? (
                <div className="py-12 flex flex-col items-center justify-center text-center px-4">
                  <div className="flex h-12 w-12 items-center justify-center rounded-full bg-surface-sunken text-ink-subtle mb-3">
                    <Bell className="h-6 w-6" />
                  </div>
                  <h3 className="text-sm font-semibold text-ink">No custom reminders yet</h3>
                  <p className="text-xs text-ink-muted mt-1 max-w-sm">
                    Create one-time or recurring reminders for your habits, meetings, reviews, or important deadlines.
                  </p>
                  <Button className="mt-4" size="sm" onClick={() => setIsAdding(true)}>
                    Add your first reminder
                  </Button>
                </div>
              ) : (
                <div className="space-y-2.5">
                  {reminders.map(r => {
                    const d = new Date(r.remindAt);
                    const formattedDate = d.toLocaleDateString(undefined, {
                      month: 'short',
                      day: 'numeric',
                      year: 'numeric'
                    });
                    const formattedTime = d.toLocaleTimeString(undefined, {
                      hour: '2-digit',
                      minute: '2-digit'
                    });

                    return (
                      <div
                        key={r.id}
                        className={cn(
                          "flex items-start justify-between gap-3 p-3.5 rounded-xl border border-line bg-surface transition-all",
                          !r.active && "opacity-60 bg-surface-sunken/40"
                        )}
                      >
                        <div className="flex items-start gap-3 min-w-0">
                          <button
                            type="button"
                            onClick={() => handleToggleActive(r)}
                            className={cn(
                              "mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-md border transition-colors",
                              r.active
                                ? "bg-indigo-600 border-indigo-600 text-white"
                                : "border-line bg-surface text-transparent hover:border-indigo-400"
                            )}
                            title={r.active ? "Click to deactivate" : "Click to activate"}
                          >
                            <CheckCircle2 className="h-3.5 w-3.5" />
                          </button>

                          <div className="min-w-0">
                            <h4 className={cn("text-sm font-bold text-ink truncate", !r.active && "line-through text-ink-muted")}>
                              {r.title}
                            </h4>
                            {r.description && (
                              <p className="text-xs text-ink-muted mt-0.5 line-clamp-1">{r.description}</p>
                            )}

                            <div className="mt-2 flex flex-wrap items-center gap-2 text-[11px] text-ink-subtle">
                              <span className="flex items-center gap-1 font-medium text-ink-muted">
                                <Calendar className="h-3 w-3" />
                                {formattedDate} at {formattedTime}
                              </span>

                              {r.repeatOption !== 'NONE' && (
                                <span className="inline-flex items-center gap-0.5 px-1.5 py-0.5 rounded-md bg-indigo-50 text-indigo-700 dark:bg-indigo-950/60 dark:text-indigo-300 font-medium">
                                  <Repeat className="h-2.5 w-2.5" />
                                  {r.repeatOption.toLowerCase()}
                                </span>
                              )}

                              <span className="inline-flex items-center gap-0.5 px-1.5 py-0.5 rounded-md bg-surface-sunken border border-line">
                                {r.deliveryPreference === 'EMAIL' ? 'Email' : r.deliveryPreference === 'IN_APP' ? 'In-app' : r.deliveryPreference === 'PUSH' ? 'Push' : 'Both'}
                              </span>
                            </div>
                          </div>
                        </div>

                        <IconButton
                          label="Delete reminder"
                          size="sm"
                          variant="ghost"
                          icon={<Trash2 className="h-4 w-4 text-rose-500" />}
                          onClick={() => handleDelete(r.id)}
                        />
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          ) : (
            <form onSubmit={handleCreateReminder} className="space-y-4">
              <div className="flex items-center justify-between border-b border-line pb-3">
                <h3 className="text-sm font-bold text-ink">New Custom Reminder</h3>
                <Button type="button" size="sm" variant="ghost" onClick={() => setIsAdding(false)}>
                  Cancel
                </Button>
              </div>

              <Field label="Reminder Title" required>
                <input
                  type="text"
                  required
                  placeholder="e.g., Weekly progress review"
                  value={title}
                  onChange={e => setTitle(e.target.value)}
                  className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-indigo-500 focus:outline-none"
                />
              </Field>

              <Field label="Description (Optional)">
                <textarea
                  rows={2}
                  placeholder="Add notes, agenda, or context..."
                  value={description}
                  onChange={e => setDescription(e.target.value)}
                  className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-indigo-500 focus:outline-none resize-none"
                />
              </Field>

              <div className="grid grid-cols-2 gap-3">
                <Field label="Date" required>
                  <input
                    type="date"
                    required
                    value={date}
                    onChange={e => setDate(e.target.value)}
                    className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-indigo-500 focus:outline-none"
                  />
                </Field>
                <Field label="Time" required>
                  <input
                    type="time"
                    required
                    value={time}
                    onChange={e => setTime(e.target.value)}
                    className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-indigo-500 focus:outline-none"
                  />
                </Field>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <Field label="Repeat">
                  <Select
                    value={repeatOption}
                    onChange={e => setRepeatOption(e.target.value as any)}
                  >
                    <option value="NONE">Does not repeat</option>
                    <option value="DAILY">Daily</option>
                    <option value="WEEKLY">Weekly</option>
                    <option value="MONTHLY">Monthly</option>
                  </Select>
                </Field>

                <Field label="Delivery Channel">
                  <Select
                    value={deliveryPreference}
                    onChange={e => setDeliveryPreference(e.target.value as any)}
                  >
                    <option value="BOTH">In-app & Email</option>
                    <option value="IN_APP">In-app only</option>
                    <option value="EMAIL">Email only</option>
                    <option value="PUSH">Push only</option>
                  </Select>
                </Field>
              </div>

              <div className="flex justify-end gap-2 pt-2 border-t border-line">
                <Button type="button" variant="secondary" onClick={() => setIsAdding(false)}>
                  Cancel
                </Button>
                <Button type="submit" disabled={saving}>
                  {saving ? 'Creating...' : 'Save Reminder'}
                </Button>
              </div>
            </form>
          )}
        </div>
      </div>
    </div>
  );
};
