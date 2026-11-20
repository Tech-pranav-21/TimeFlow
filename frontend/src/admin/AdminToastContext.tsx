import React, { createContext, useCallback, useContext, useState } from 'react';
import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';

export type ToastTone = 'success' | 'error' | 'info';

export interface ToastMessage {
  id: string;
  tone: ToastTone;
  message: string;
}

interface ToastContextValue {
  showSuccess: (message: string) => void;
  showError: (message: string) => void;
  showInfo: (message: string) => void;
  dismiss: (id: string) => void;
}

const AdminToastContext = createContext<ToastContextValue | null>(null);

export const useAdminToast = (): ToastContextValue => {
  const ctx = useContext(AdminToastContext);
  if (!ctx) {
    // Return dummy fallbacks if outside provider so it never crashes
    return {
      showSuccess: (m: string) => console.log('Toast success:', m),
      showError: (m: string) => console.error('Toast error:', m),
      showInfo: (m: string) => console.info('Toast info:', m),
      dismiss: () => {},
    };
  }
  return ctx;
};

export const AdminToastProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [toasts, setToasts] = useState<ToastMessage[]>([]);

  const addToast = useCallback((tone: ToastTone, message: string) => {
    const id = `toast-${Date.now()}-${Math.random().toString(36).substring(2, 6)}`;
    setToasts(prev => [...prev, { id, tone, message }]);
    setTimeout(() => {
      setToasts(prev => prev.filter(t => t.id !== id));
    }, 4000);
  }, []);

  const showSuccess = useCallback((message: string) => addToast('success', message), [addToast]);
  const showError = useCallback((message: string) => addToast('error', message), [addToast]);
  const showInfo = useCallback((message: string) => addToast('info', message), [addToast]);
  const dismiss = useCallback((id: string) => {
    setToasts(prev => prev.filter(t => t.id !== id));
  }, []);

  return (
    <AdminToastContext.Provider value={{ showSuccess, showError, showInfo, dismiss }}>
      {children}
      <div
        aria-live="polite"
        aria-atomic="true"
        className="pointer-events-none fixed bottom-4 right-4 z-50 flex max-w-sm flex-col gap-2.5"
      >
        {toasts.map(t => (
          <div
            key={t.id}
            role="status"
            className={`pointer-events-auto flex items-center justify-between gap-3 rounded-card border px-4 py-3 text-sm shadow-xl backdrop-blur-sm transition-all duration-200 animate-in fade-in slide-in-from-bottom-2 ${
              t.tone === 'success'
                ? 'border-emerald-500/40 bg-slate-900/95 text-emerald-300'
                : t.tone === 'error'
                ? 'border-rose-500/40 bg-slate-900/95 text-rose-300'
                : 'border-brand-500/40 bg-slate-900/95 text-brand-300'
            }`}
          >
            <div className="flex items-center gap-2.5">
              {t.tone === 'success' && <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-400" />}
              {t.tone === 'error' && <AlertCircle className="h-4 w-4 shrink-0 text-rose-400" />}
              {t.tone === 'info' && <Info className="h-4 w-4 shrink-0 text-brand-400" />}
              <span className="font-medium text-slate-100">{t.message}</span>
            </div>
            <button
              type="button"
              onClick={() => dismiss(t.id)}
              className="text-slate-400 hover:text-white"
              aria-label="Dismiss notification"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        ))}
      </div>
    </AdminToastContext.Provider>
  );
};
