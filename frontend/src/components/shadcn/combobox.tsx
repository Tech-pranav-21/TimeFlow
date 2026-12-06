import * as React from "react"
import { CheckIcon, ChevronsUpDownIcon, Loader2Icon, XIcon } from "lucide-react"
import {
  Command,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from "@/src/components/shadcn/command"
import {
  Popover,
  PopoverContent,
  PopoverTrigger,
} from "@/src/components/shadcn/popover"
import { cn } from "@/src/lib/utils"

export interface ComboboxOption {
  value: string
  label: string
  description?: string
  disabled?: boolean
  keywords?: string[]
  icon?: React.ReactNode
}

export interface ComboboxProps {
  options: ComboboxOption[]
  value?: string
  onValueChange?: (value: string) => void
  placeholder?: string
  searchPlaceholder?: string
  emptyMessage?: React.ReactNode
  loading?: boolean
  loadingMessage?: string
  clearable?: boolean
  clearLabel?: string
  disabled?: boolean
  id?: string
  ariaLabel?: string
  ariaLabelledBy?: string
  ariaDescribedBy?: string
  ariaInvalid?: boolean
  className?: string
  contentClassName?: string
  align?: "start" | "center" | "end"
}

export function Combobox({
  options,
  value = "",
  onValueChange,
  placeholder = "Select an option...",
  searchPlaceholder = "Search...",
  emptyMessage = "No matching options found.",
  loading = false,
  loadingMessage = "Loading options...",
  clearable = false,
  clearLabel = "Clear selection",
  disabled = false,
  id,
  ariaLabel,
  ariaLabelledBy,
  ariaDescribedBy,
  ariaInvalid,
  className,
  contentClassName,
  align = "start",
}: ComboboxProps) {
  const [open, setOpen] = React.useState(false)
  const listId = React.useId()

  const selectedOption = React.useMemo(
    () => options.find((opt) => opt.value === value) ?? null,
    [options, value]
  )

  const handleSelect = (nextValue: string) => {
    if (nextValue === value && clearable) {
      onValueChange?.("")
    } else {
      onValueChange?.(nextValue)
    }
    setOpen(false)
  }

  const showClear = clearable && Boolean(selectedOption) && !disabled

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <div className={cn("relative flex w-full items-center", className)}>
        <PopoverTrigger asChild>
          <button
            id={id}
            type="button"
            role="combobox"
            aria-expanded={open}
            aria-controls={listId}
            aria-haspopup="listbox"
            aria-label={ariaLabel}
            aria-labelledby={ariaLabelledBy}
            aria-describedby={ariaDescribedBy}
            aria-invalid={ariaInvalid || undefined}
            disabled={disabled}
            className={cn(
              "flex min-h-10 w-full items-center justify-between gap-2 rounded-control border border-field bg-surface px-3 py-2 text-left text-base text-ink shadow-xs transition-colors sm:text-sm pointer-coarse:min-h-11",
              "hover:border-ink-subtle focus-visible:border-brand-600 focus-visible:outline-2 focus-visible:outline-offset-0 focus-visible:outline-brand-500",
              "disabled:cursor-not-allowed disabled:bg-surface-sunken disabled:text-ink-subtle disabled:hover:border-field",
              "aria-[invalid=true]:border-rose-600 aria-[invalid=true]:focus-visible:outline-rose-600",
              showClear && "pr-14"
            )}
          >
            <span className="flex min-w-0 flex-1 items-center gap-2">
              {selectedOption?.icon && (
                <span className="shrink-0" aria-hidden="true">
                  {selectedOption.icon}
                </span>
              )}
              <span
                className={cn(
                  "truncate",
                  !selectedOption && "text-ink-subtle"
                )}
              >
                {selectedOption ? selectedOption.label : placeholder}
              </span>
            </span>
            <ChevronsUpDownIcon
              className="size-4 shrink-0 text-ink-muted opacity-70"
              aria-hidden="true"
            />
          </button>
        </PopoverTrigger>

        {showClear && (
          <button
            type="button"
            aria-label={clearLabel}
            onClick={() => onValueChange?.("")}
            className="absolute right-8 top-1/2 flex size-6 -translate-y-1/2 items-center justify-center rounded-sm text-ink-muted transition-colors hover:bg-surface-sunken hover:text-ink focus-visible:outline-2 focus-visible:outline-brand-500"
          >
            <XIcon className="size-3.5" aria-hidden="true" />
          </button>
        )}
      </div>

      <PopoverContent
        align={align}
        className={cn(
          "w-[var(--radix-popover-trigger-width)] max-w-[calc(100vw-2rem)] p-0",
          contentClassName
        )}
      >
        <Command>
          <CommandInput placeholder={searchPlaceholder} />
          <CommandList id={listId} role="listbox" aria-busy={loading || undefined}>
            {loading ? (
              <div
                role="status"
                className="flex items-center justify-center gap-2 py-6 text-sm text-muted-foreground"
              >
                <Loader2Icon className="size-4 animate-spin" aria-hidden="true" />
                <span>{loadingMessage}</span>
              </div>
            ) : (
              <>
                <CommandEmpty>{emptyMessage}</CommandEmpty>
                <CommandGroup>
                  {options.map((option) => {
                    const isSelected = option.value === value
                    return (
                      <CommandItem
                        key={option.value}
                        value={option.value}
                        keywords={[
                          option.label,
                          ...(option.description ? [option.description] : []),
                          ...(option.keywords ?? []),
                        ]}
                        disabled={option.disabled}
                        aria-selected={isSelected}
                        onSelect={() => handleSelect(option.value)}
                        className="min-h-9 cursor-pointer pointer-coarse:min-h-11"
                      >
                        <CheckIcon
                          className={cn(
                            "size-4 shrink-0 transition-opacity",
                            isSelected ? "opacity-100 text-brand-600" : "opacity-0"
                          )}
                          aria-hidden="true"
                        />
                        {option.icon && (
                          <span className="shrink-0" aria-hidden="true">
                            {option.icon}
                          </span>
                        )}
                        <div className="min-w-0 flex-1">
                          <p className="truncate font-medium">{option.label}</p>
                          {option.description && (
                            <p className="truncate text-xs text-muted-foreground">
                              {option.description}
                            </p>
                          )}
                        </div>
                      </CommandItem>
                    )
                  })}
                </CommandGroup>
              </>
            )}
          </CommandList>
        </Command>
      </PopoverContent>
    </Popover>
  )
}
