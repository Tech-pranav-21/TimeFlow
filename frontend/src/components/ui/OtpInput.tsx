import React, { useRef, useEffect } from 'react';
import { cn } from './cn.js';

export interface OtpInputProps {
  value: string;
  onChange: (value: string) => void;
  disabled?: boolean;
  autoFocus?: boolean;
  onComplete?: (value: string) => void;
  className?: string;
}

export const OtpInput: React.FC<OtpInputProps> = ({
  value,
  onChange,
  disabled = false,
  autoFocus = true,
  onComplete,
  className,
}) => {
  const inputsRef = useRef<(HTMLInputElement | null)[]>([]);
  const length = 6;

  // Split value into array of 6 characters
  const digits = Array.from({ length }, (_, i) => value[i] || '');

  useEffect(() => {
    if (autoFocus && inputsRef.current[0] && !disabled) {
      inputsRef.current[0].focus();
    }
  }, [autoFocus, disabled]);

  const handleChange = (index: number, e: React.ChangeEvent<HTMLInputElement>) => {
    const val = e.target.value;
    // Only accept numeric characters
    const numericChar = val.replace(/\D/g, '');

    if (!numericChar) {
      // Clear this digit
      const nextDigits = [...digits];
      nextDigits[index] = '';
      const nextVal = nextDigits.join('');
      onChange(nextVal);
      return;
    }

    // If multiple digits pasted or typed (e.g. autocompleted)
    if (numericChar.length > 1) {
      handlePasteDirect(index, numericChar);
      return;
    }

    const nextDigits = [...digits];
    nextDigits[index] = numericChar;
    const nextVal = nextDigits.join('');
    onChange(nextVal);

    if (index < length - 1) {
      inputsRef.current[index + 1]?.focus();
    }

    if (nextVal.length === length && onComplete) {
      onComplete(nextVal);
    }
  };

  const handleKeyDown = (index: number, e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Backspace') {
      if (!digits[index] && index > 0) {
        inputsRef.current[index - 1]?.focus();
      }
    } else if (e.key === 'ArrowLeft' && index > 0) {
      e.preventDefault();
      inputsRef.current[index - 1]?.focus();
    } else if (e.key === 'ArrowRight' && index < length - 1) {
      e.preventDefault();
      inputsRef.current[index + 1]?.focus();
    }
  };

  const handlePasteDirect = (startIndex: number, pastedText: string) => {
    const numericChars = pastedText.replace(/\D/g, '').slice(0, length);
    if (!numericChars) return;

    const nextDigits = [...digits];
    for (let i = 0; i < numericChars.length && startIndex + i < length; i++) {
      nextDigits[startIndex + i] = numericChars[i];
    }
    const nextVal = nextDigits.join('').slice(0, length);
    onChange(nextVal);

    const nextFocusIndex = Math.min(startIndex + numericChars.length, length - 1);
    inputsRef.current[nextFocusIndex]?.focus();

    if (nextVal.length === length && onComplete) {
      onComplete(nextVal);
    }
  };

  const handlePaste = (e: React.ClipboardEvent<HTMLInputElement>) => {
    e.preventDefault();
    const pastedData = e.clipboardData.getData('text');
    handlePasteDirect(0, pastedData);
  };

  return (
    <div className={cn('flex items-center justify-between gap-2 sm:gap-3', className)}>
      {Array.from({ length }).map((_, index) => (
        <input
          key={index}
          ref={el => (inputsRef.current[index] = el)}
          type="text"
          inputMode="numeric"
          autoComplete={index === 0 ? 'one-time-code' : 'off'}
          maxLength={1}
          value={digits[index]}
          disabled={disabled}
          onChange={e => handleChange(index, e)}
          onKeyDown={e => handleKeyDown(index, e)}
          onPaste={handlePaste}
          onFocus={e => e.target.select()}
          aria-label={`Verification code digit ${index + 1} of 6`}
          className={cn(
            'h-12 w-10 sm:h-14 sm:w-12 text-center text-xl font-bold rounded-lg border text-ink bg-surface',
            'transition-colors duration-150 outline-none',
            'focus:border-brand-500 focus:ring-2 focus:ring-brand-500/20',
            digits[index] ? 'border-brand-600 bg-brand-50/20 dark:bg-brand-950/20' : 'border-line',
            disabled && 'opacity-50 cursor-not-allowed bg-surface-sunken'
          )}
        />
      ))}
    </div>
  );
};
