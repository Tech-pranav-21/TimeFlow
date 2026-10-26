import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { AlertTriangle, HelpCircle } from 'lucide-react';
import { Button } from './Button.js';
import { Dialog } from './Dialog.js';

export interface ConfirmOptions {
  title: string;
  /** The question or explanation under the title. */
  message?: React.ReactNode;
  /** An optional bulleted list of what will happen (for example what a reset deletes). */
  details?: string[];
  confirmLabel?: string;
  cancelLabel?: string;
  /** "danger" is for deleting or anything that cannot be undone: the confirm button is red and Cancel has focus first. */
  tone?: 'danger' | 'default';
}

export type ConfirmFn = (options: ConfirmOptions) => Promise<boolean>;

const ConfirmContext = createContext<ConfirmFn | null>(null);

interface Pending {
  options: ConfirmOptions;
  resolve: (answer: boolean) => void;
}

/**
 * Replaces the browser's confirm() popup with an accessible, consistently styled dialog. `await confirm({...})`
 * resolves to true only when the person presses the confirm button; Escape, Cancel and the close button all give false.
 */
export const ConfirmProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [pending, setPending] = useState<Pending | null>(null);
  const pendingRef = useRef<Pending | null>(null);

  const confirm = useCallback<ConfirmFn>(options => {
    return new Promise<boolean>(resolve => {
      pendingRef.current?.resolve(false); // a second question replaces the first one, which counts as "no"
      const next = { options, resolve };
      pendingRef.current = next;
      setPending(next);
    });
  }, []);

  const settle = useCallback((answer: boolean) => {
    const current = pendingRef.current;
    pendingRef.current = null;
    setPending(null);
    current?.resolve(answer);
  }, []);

  // Never leave a caller waiting forever if the provider goes away.
  useEffect(() => () => pendingRef.current?.resolve(false), []);

  const o = pending?.options;
  const danger = o?.tone === 'danger';

  return (
    <ConfirmContext.Provider value={confirm}>
      {children}
      <Dialog
        open={!!pending}
        onClose={() => settle(false)}
        role="alertdialog"
        size="md"
        title={o?.title ?? ''}
        description={o?.message}
        icon={danger ? <AlertTriangle /> : <HelpCircle />}
        closeOnBackdrop
        footer={
          <>
            <Button variant="secondary" onClick={() => settle(false)} data-autofocus={danger ? '' : undefined}>
              {o?.cancelLabel ?? 'Cancel'}
            </Button>
            <Button variant={danger ? 'danger' : 'primary'} onClick={() => settle(true)} data-autofocus={danger ? undefined : ''}>
              {o?.confirmLabel ?? 'Confirm'}
            </Button>
          </>
        }
      >
        {o?.details && o.details.length > 0 && (
          <ul className="mt-1 list-disc space-y-1 pl-5 text-sm text-ink-soft">
            {o.details.map(d => (
              <li key={d}>{d}</li>
            ))}
          </ul>
        )}
      </Dialog>
    </ConfirmContext.Provider>
  );
};

export function useConfirm(): ConfirmFn {
  const confirm = useContext(ConfirmContext);
  if (!confirm) {
    throw new Error('useConfirm must be used within a ConfirmProvider');
  }
  return confirm;
}
