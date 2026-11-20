import React, { useCallback, useEffect, useState } from 'react';
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Legend,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import {
  Activity,
  AlertTriangle,
  Calendar,
  CheckCircle2,
  Clock,
  Layers,
  RefreshCw,
  TrendingUp,
  UserCheck,
  UserX,
  Users,
} from 'lucide-react';
import { adminApi, type AdminAnalyticsData } from './adminApi.js';
import { AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import { ADMIN_CARD, ADMIN_SECTION_LABEL, adminButton } from './adminStyles.js';
import type { AdminSection } from './adminRoute.js';

const STATUS_COLORS: Record<string, string> = {
  Active: '#10b981', // emerald-500
  'Temporarily Banned': '#f59e0b', // amber-500
  Disabled: '#f43f5e', // rose-500
};

const VERIF_COLORS = ['#6366f1', '#94a3b8']; // indigo-500, slate-400

const RANGES = [
  { id: '7d', label: 'Last 7 Days' },
  { id: '14d', label: 'Last 14 Days' },
  { id: '30d', label: 'Last 30 Days' },
  { id: '90d', label: 'Last 90 Days' },
];

export const AdminAnalyticsPage: React.FC<{ onNavigate: (section: AdminSection) => void }> = ({ onNavigate }) => {
  const [range, setRange] = useState('30d');
  const [data, setData] = useState<AdminAnalyticsData | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async (r: string) => {
    setLoading(true);
    setError('');
    try {
      const res = await adminApi.getAnalytics(r);
      setData(res);
    } catch (e: any) {
      setError(e.message || 'Failed to load analytics data.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load(range);
  }, [load, range]);

  const statusPieData = data
    ? [
        { name: 'Active', value: data.statusDistribution.active },
        { name: 'Temporarily Banned', value: data.statusDistribution.temporarilyBanned },
        { name: 'Disabled', value: data.statusDistribution.disabled },
      ].filter(d => d.value > 0)
    : [];

  const verifPieData = data
    ? [
        { name: 'Verified', value: data.verificationStats.verified },
        { name: 'Unverified', value: data.verificationStats.unverified },
      ].filter(d => d.value > 0)
    : [];

  return (
    <AdminPage title="Analytics & Trends" section="analytics" onNavigate={onNavigate}>
      {/* Top Controls */}
      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-1.5 rounded-control border border-slate-800 bg-slate-900/60 p-1">
          {RANGES.map(r => (
            <button
              key={r.id}
              type="button"
              onClick={() => setRange(r.id)}
              className={`rounded-control px-3 py-1.5 text-xs font-semibold transition-colors ${
                range === r.id
                  ? 'bg-brand-500 text-white shadow-sm'
                  : 'text-slate-400 hover:text-white'
              }`}
            >
              {r.label}
            </button>
          ))}
        </div>

        <button
          type="button"
          onClick={() => load(range)}
          disabled={loading}
          className={adminButton('secondary')}
          aria-label="Refresh analytics"
        >
          <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
          Refresh
        </button>
      </div>

      {error && (
        <AdminNotice tone="danger" className="mb-6">
          {error}
        </AdminNotice>
      )}

      {loading && !data ? (
        <AnalyticsLoadingSkeleton />
      ) : data ? (
        <div className="space-y-8">
          {/* Key Metric Highlights */}
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            <MetricCard
              label="Total Registered Users"
              value={data.userActivityOverview.totalUsers.toLocaleString()}
              icon={Users}
              tone="neutral"
            />
            <MetricCard
              label="Active Accounts"
              value={data.userActivityOverview.activeUsers.toLocaleString()}
              icon={UserCheck}
              tone="active"
            />
            <MetricCard
              label="Inactive (> 30d)"
              value={data.userActivityOverview.inactiveUsers.toLocaleString()}
              icon={UserX}
              tone="warning"
            />
            <MetricCard
              label="Email Verification Rate"
              value={`${data.verificationStats.rate}%`}
              icon={CheckCircle2}
              tone="neutral"
            />
          </div>

          {/* Registration Trends Chart (Area Chart) */}
          <section className={`${ADMIN_CARD} p-4 sm:p-6`} aria-labelledby="chart-reg-trends">
            <div className="mb-4 flex items-center justify-between">
              <div>
                <h2 id="chart-reg-trends" className="text-base font-semibold text-white">
                  Registration Growth & Daily Signups
                </h2>
                <p className="text-xs text-slate-400">
                  Daily new user registrations and cumulative user trajectory
                </p>
              </div>
              <TrendingUp className="h-5 w-5 text-brand-400" />
            </div>

            <div className="h-72 w-full">
              <ResponsiveContainer width="100%" height="100%">
                <AreaChart data={data.registrationTrends} margin={{ top: 10, right: 10, left: -20, bottom: 0 }}>
                  <defs>
                    <linearGradient id="colorCount" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="5%" stopColor="#6366f1" stopOpacity={0.8} />
                      <stop offset="95%" stopColor="#6366f1" stopOpacity={0.0} />
                    </linearGradient>
                    <linearGradient id="colorCum" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="5%" stopColor="#10b981" stopOpacity={0.3} />
                      <stop offset="95%" stopColor="#10b981" stopOpacity={0.0} />
                    </linearGradient>
                  </defs>
                  <CartesianGrid strokeDasharray="3 3" stroke="#334155" />
                  <XAxis dataKey="label" stroke="#94a3b8" fontSize={12} tickLine={false} />
                  <YAxis stroke="#94a3b8" fontSize={12} tickLine={false} />
                  <Tooltip
                    contentStyle={{ backgroundColor: '#0f172a', borderColor: '#334155', borderRadius: '8px' }}
                    itemStyle={{ color: '#f8fafc', fontSize: '12px' }}
                  />
                  <Legend wrapperStyle={{ fontSize: '12px', color: '#94a3b8' }} />
                  <Area
                    type="monotone"
                    dataKey="count"
                    name="Daily Signups"
                    stroke="#6366f1"
                    fillOpacity={1}
                    fill="url(#colorCount)"
                  />
                  <Area
                    type="monotone"
                    dataKey="cumulative"
                    name="Total Users"
                    stroke="#10b981"
                    fillOpacity={1}
                    fill="url(#colorCum)"
                  />
                </AreaChart>
              </ResponsiveContainer>
            </div>
          </section>

          {/* Monthly Registrations & Status Distribution */}
          <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
            {/* Monthly Bar Chart */}
            <section className={`${ADMIN_CARD} p-4 sm:p-6`} aria-labelledby="chart-monthly">
              <div className="mb-4 flex items-center justify-between">
                <div>
                  <h2 id="chart-monthly" className="text-base font-semibold text-white">
                    Monthly Registration History
                  </h2>
                  <p className="text-xs text-slate-400">Past 6 months registration volume</p>
                </div>
                <Calendar className="h-5 w-5 text-indigo-400" />
              </div>

              <div className="h-64 w-full">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={data.monthlyRegistrations} margin={{ top: 10, right: 10, left: -20, bottom: 0 }}>
                    <CartesianGrid strokeDasharray="3 3" stroke="#334155" />
                    <XAxis dataKey="label" stroke="#94a3b8" fontSize={12} tickLine={false} />
                    <YAxis stroke="#94a3b8" fontSize={12} tickLine={false} />
                    <Tooltip
                      contentStyle={{ backgroundColor: '#0f172a', borderColor: '#334155', borderRadius: '8px' }}
                      itemStyle={{ color: '#f8fafc', fontSize: '12px' }}
                    />
                    <Bar dataKey="count" name="New Users" fill="#6366f1" radius={[4, 4, 0, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </section>

            {/* Account Status Distribution */}
            <section className={`${ADMIN_CARD} p-4 sm:p-6`} aria-labelledby="chart-status">
              <div className="mb-4 flex items-center justify-between">
                <div>
                  <h2 id="chart-status" className="text-base font-semibold text-white">
                    Account Status Distribution
                  </h2>
                  <p className="text-xs text-slate-400">Current state of registered accounts</p>
                </div>
                <Activity className="h-5 w-5 text-emerald-400" />
              </div>

              {statusPieData.length === 0 ? (
                <p className="py-20 text-center text-sm text-slate-400">No account data available.</p>
              ) : (
                <div className="flex h-64 items-center justify-center">
                  <ResponsiveContainer width="100%" height="100%">
                    <PieChart>
                      <Pie
                        data={statusPieData}
                        cx="50%"
                        cy="50%"
                        innerRadius={50}
                        outerRadius={80}
                        paddingAngle={5}
                        dataKey="value"
                      >
                        {statusPieData.map(entry => (
                          <Cell key={`cell-${entry.name}`} fill={STATUS_COLORS[entry.name] || '#64748b'} />
                        ))}
                      </Pie>
                      <Tooltip
                        contentStyle={{ backgroundColor: '#0f172a', borderColor: '#334155', borderRadius: '8px' }}
                        itemStyle={{ color: '#f8fafc', fontSize: '12px' }}
                      />
                      <Legend wrapperStyle={{ fontSize: '12px', color: '#94a3b8' }} />
                    </PieChart>
                  </ResponsiveContainer>
                </div>
              )}
            </section>
          </div>

          {/* User Productivity & Platform Aggregates */}
          <section className={`${ADMIN_CARD} p-4 sm:p-6`} aria-labelledby="platform-usage-heading">
            <h2 id="platform-usage-heading" className={`${ADMIN_SECTION_LABEL} mb-4`}>
              Platform-Wide Usage & Productivity Metrics
            </h2>

            <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
              <div className="rounded-control bg-slate-900/60 p-4 border border-slate-800">
                <p className="text-xs font-medium text-slate-400">Total User Tasks</p>
                <p className="mt-1 text-2xl font-semibold text-white">
                  {data.userActivityOverview.totalTasks.toLocaleString()}
                </p>
              </div>

              <div className="rounded-control bg-slate-900/60 p-4 border border-slate-800">
                <p className="text-xs font-medium text-slate-400">Completed Tasks</p>
                <p className="mt-1 text-2xl font-semibold text-emerald-400">
                  {data.userActivityOverview.completedTasks.toLocaleString()}
                </p>
              </div>

              <div className="rounded-control bg-slate-900/60 p-4 border border-slate-800">
                <p className="text-xs font-medium text-slate-400">Tracked Focus Time</p>
                <p className="mt-1 text-2xl font-semibold text-brand-300">
                  {Math.round(data.userActivityOverview.totalTrackedMinutes / 60)} hrs
                </p>
              </div>

              <div className="rounded-control bg-slate-900/60 p-4 border border-slate-800">
                <p className="text-xs font-medium text-slate-400">Roadmap Topics</p>
                <p className="mt-1 text-2xl font-semibold text-white">
                  {data.userActivityOverview.totalRoadmapTopics.toLocaleString()}
                </p>
              </div>
            </div>
          </section>
        </div>
      ) : null}
    </AdminPage>
  );
};

const MetricCard: React.FC<{
  label: string;
  value: string;
  icon: React.ComponentType<{ className?: string }>;
  tone: 'neutral' | 'active' | 'warning';
}> = ({ label, value, icon: Icon, tone }) => {
  const toneClasses = {
    neutral: 'text-white',
    active: 'text-emerald-400',
    warning: 'text-amber-400',
  };

  return (
    <div className={`${ADMIN_CARD} flex flex-col justify-between p-4 sm:p-5`}>
      <div className="flex items-center justify-between">
        <p className="text-xs font-medium leading-snug text-slate-300">{label}</p>
        <Icon className="h-4 w-4 text-slate-400" />
      </div>
      <p className={`mt-3 text-2xl font-bold tabular-nums sm:text-3xl ${toneClasses[tone]}`}>{value}</p>
    </div>
  );
};

const AnalyticsLoadingSkeleton: React.FC = () => (
  <div className="space-y-6" aria-busy="true">
    <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
      {[1, 2, 3, 4].map(i => (
        <div key={i} className={`${ADMIN_CARD} h-24 animate-pulse p-4`} />
      ))}
    </div>
    <div className={`${ADMIN_CARD} h-80 animate-pulse p-6`} />
    <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
      <div className={`${ADMIN_CARD} h-72 animate-pulse p-6`} />
      <div className={`${ADMIN_CARD} h-72 animate-pulse p-6`} />
    </div>
  </div>
);
