import React, { useState, useEffect } from 'react';
import {
  User as UserIcon,
  Save,
  Mail,
  Briefcase,
  Target,
  Sparkles,
  Clock,
  CheckCircle2,
  Calendar,
} from 'lucide-react';
import { api } from '../../api.js';
import { useAuth } from '../../context/AuthContext.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import type { UserProfile } from '../../types.js';
import {
  Badge,
  Button,
  Card,
  Field,
  Input,
  PageHeader,
  ProgressBar,
  SectionHeading,
  Select,
  Textarea,
} from '../ui/index.js';

export const ProfileView: React.FC = () => {
  const { user } = useAuth();
  const { profile, refreshProfile, showToast } = useTimeFlow();

  const [fullName, setFullName] = useState(profile?.fullName || '');
  const [role, setRole] = useState(profile?.role || 'professional');
  const [position, setPosition] = useState(profile?.position || '');
  const [weeklyTargetHours, setWeeklyTargetHours] = useState(profile?.weeklyTargetHours || 40);
  const [workStyle, setWorkStyle] = useState(profile?.workStyle || '');
  const [goals, setGoals] = useState(
    profile?.primaryGoals?.length ? profile.primaryGoals.join('\n') : (profile?.mainGoal || '')
  );
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (profile) {
      setFullName(profile.fullName || '');
      setRole(profile.role || 'professional');
      setPosition(profile.position || '');
      setWeeklyTargetHours(profile.weeklyTargetHours || 40);
      setWorkStyle(profile.workStyle || '');
      setGoals(
        profile.primaryGoals?.length ? profile.primaryGoals.join('\n') : (profile.mainGoal || '')
      );
    }
  }, [profile]);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const parsedGoals = goals
      .split('\n')
      .map(g => g.trim())
      .filter(Boolean);
    const joinedGoals = parsedGoals.join('\n');
    if (joinedGoals.length > 2000) {
      showToast('Primary goals must not exceed 2000 characters', 'error');
      return;
    }
    setLoading(true);
    try {
      await api.updateProfile({
        fullName: fullName.trim(),
        role: role as any,
        position: position.trim() || undefined,
        weeklyTargetHours: Number(weeklyTargetHours) || 40,
        workStyle: workStyle.trim() || undefined,
        mainGoal: joinedGoals,
        primaryGoals: parsedGoals,
      });

      await refreshProfile();
      showToast('Profile updated successfully!', 'success');
    } catch (e: any) {
      showToast(e.message || 'Failed to update profile', 'error');
    } finally {
      setLoading(false);
    }
  };

  const displayName = fullName || user?.username || '';
  const dailyAverageHours = (Number(weeklyTargetHours) / 7).toFixed(1);

  return (
    <div className="space-y-6 pb-12">
      <PageHeader
        title="Profile"
        description="Your identity, professional role, and weekly productivity commitments."
      />

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
        {/* Left Column: Profile Card & Productivity Targets */}
        <div className="space-y-6 lg:col-span-4">
          {/* Identity Card */}
          <Card className="flex flex-col items-center p-6 text-center shadow-card">
            <span
              aria-hidden="true"
              className="flex h-20 w-20 shrink-0 items-center justify-center rounded-2xl bg-brand-600 text-2xl font-bold text-white shadow-pop ring-4 ring-brand-100"
            >
              {displayName.trim().charAt(0).toUpperCase() || '?'}
            </span>

            <h2 className="mt-4 text-lg font-bold text-ink">{displayName || 'Account'}</h2>
            <p className="text-sm text-ink-muted">{position || 'TimeFlow Member'}</p>

            <div className="mt-2 flex flex-wrap items-center justify-center gap-1.5">
              <Badge tone="brand">
                {role ? role.replace('_', ' ') : 'Professional'}
              </Badge>
              <Badge tone="success">Active Account</Badge>
            </div>

            {user?.email && (
              <div className="mt-5 flex max-w-full min-w-0 items-center gap-2 rounded-control bg-surface-sunken px-3.5 py-2 text-xs text-ink-soft">
                <Mail aria-hidden="true" className="h-3.5 w-3.5 text-ink-muted shrink-0" />
                <span className="truncate">{user.email}</span>
              </div>
            )}
          </Card>

          {/* Weekly Commitment Stats */}
          <Card className="space-y-4">
            <SectionHeading
              icon={<Target />}
              title="Target overview"
              description="Your configured focus goals."
            />

            <div className="space-y-3 pt-1">
              <div className="flex items-center justify-between text-sm">
                <span className="text-ink-muted">Weekly target</span>
                <span className="text-lg font-bold tabular-nums text-brand-700">
                  {weeklyTargetHours} hrs / wk
                </span>
              </div>

              <div className="flex items-center justify-between text-sm">
                <span className="text-ink-muted">Daily target pace</span>
                <span className="font-semibold tabular-nums text-ink">
                  ~{dailyAverageHours} hrs / day
                </span>
              </div>

              {workStyle && (
                <div className="rounded-control bg-surface-sunken p-3 text-xs leading-relaxed text-ink-muted">
                  <span className="font-semibold text-ink-soft">Work style: </span>
                  {workStyle}
                </div>
              )}
            </div>
          </Card>

          {/* Quick Productivity Tip */}
          <Card tone="brand" className="space-y-2">
            <div className="flex items-center gap-2 text-xs font-semibold text-brand-800">
              <Sparkles aria-hidden="true" className="h-4 w-4 text-brand-600" />
              Productivity guidance
            </div>
            <p className="text-xs leading-relaxed text-ink-soft">
              Setting realistic weekly target hours helps TimeFlow calibrate your dashboard schedule and prevents burnout across long learning stretches.
            </p>
          </Card>
        </div>

        {/* Right Column: Edit Profile Form */}
        <div className="lg:col-span-8">
          <Card as="section" aria-labelledby="profile-form-title" className="shadow-card">
            <SectionHeading
              id="profile-form-title"
              icon={<UserIcon />}
              title="Personal & professional profile"
              description="Keep your personal details and career ambitions up to date."
            />

            <form onSubmit={handleSubmit} className="mt-6 space-y-5">
              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <Field label="Full name">
                  <Input
                    value={fullName}
                    onChange={e => setFullName(e.target.value)}
                    placeholder="e.g. Alex Rivers"
                    autoComplete="name"
                  />
                </Field>

                <Field label="Role type">
                  <Select value={role} onChange={e => setRole(e.target.value as any)}>
                    <option value="student">Student</option>
                    <option value="office_worker">Office Worker</option>
                    <option value="professional">Professional / Specialist</option>
                    <option value="freelancer">Freelancer</option>
                    <option value="general">General User</option>
                  </Select>
                </Field>
              </div>

              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <Field label="Specific title / field">
                  <Input
                    value={position}
                    onChange={e => setPosition(e.target.value)}
                    placeholder="e.g. Computer Science Student / Senior Engineer"
                  />
                </Field>

                <Field label="Weekly target hours" hint="Between 5 and 100 hours.">
                  <Input
                    type="number"
                    min={5}
                    max={100}
                    inputMode="numeric"
                    className="tabular-nums"
                    value={weeklyTargetHours}
                    onChange={e => setWeeklyTargetHours(Number(e.target.value))}
                  />
                </Field>
              </div>

              <Field label="Work & study style">
                <Input
                  value={workStyle}
                  onChange={e => setWorkStyle(e.target.value)}
                  placeholder="e.g. Deep morning focus sessions, flexible afternoons, 45m Pomodoro cycles"
                />
              </Field>

              <Field label="Primary goals & targets" hint="One goal per line.">
                <Textarea
                  rows={5}
                  value={goals}
                  onChange={e => setGoals(e.target.value)}
                  placeholder={'Master Distributed Systems\nMaintain 30 hours of focused study weekly\nComplete semester assignments ahead of deadlines'}
                  className="resize-y"
                />
              </Field>

              <div className="flex justify-end border-t border-line pt-5">
                <Button
                  type="submit"
                  loading={loading}
                  leadingIcon={<Save aria-hidden="true" className="h-4 w-4" />}
                >
                  {loading ? 'Saving…' : 'Save profile changes'}
                </Button>
              </div>
            </form>
          </Card>
        </div>
      </div>
    </div>
  );
};
