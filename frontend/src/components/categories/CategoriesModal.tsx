import React, { useState } from 'react';
import { X, Plus, Trash2, Edit2, Check, Tag } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import type { Category } from '../../types.js';
import { Button, Dialog, Field, IconButton, Input, useConfirm } from '../ui/index.js';

interface Props {
  isOpen: boolean;
  onClose: () => void;
}

const COLOR_PALETTE = [
  '#3B82F6', // Blue
  '#8B5CF6', // Purple
  '#EC4899', // Pink
  '#EF4444', // Red
  '#F59E0B', // Amber
  '#10B981', // Emerald
  '#06B6D4', // Cyan
  '#6366F1', // Indigo
  '#64748B', // Slate
];

const COLOR_NAMES: Record<string, string> = {
  '#3B82F6': 'Blue',
  '#8B5CF6': 'Purple',
  '#EC4899': 'Pink',
  '#EF4444': 'Red',
  '#F59E0B': 'Amber',
  '#10B981': 'Emerald',
  '#06B6D4': 'Cyan',
  '#6366F1': 'Indigo',
  '#64748B': 'Slate',
};

/** The colour choices for a category: each is a named button, and the chosen one shows a check, so colour is never the only cue. */
const ColorSwatches: React.FC<{ label: string; value: string; onChange: (c: string) => void }> = ({ label, value, onChange }) => (
  <div role="group" aria-label={label} className="flex flex-wrap items-center gap-1.5">
    {COLOR_PALETTE.map(c => {
      const selected = value.toUpperCase() === c;
      return (
        <button
          key={c}
          type="button"
          aria-pressed={selected}
          aria-label={COLOR_NAMES[c] ?? c}
          title={COLOR_NAMES[c] ?? c}
          onClick={() => onChange(c)}
          className={`flex h-7 w-7 items-center justify-center rounded-full text-white transition-transform hover:scale-110 pointer-coarse:h-9 pointer-coarse:w-9 ${selected ? 'ring-2 ring-ink ring-offset-2' : ''}`}
          style={{ backgroundColor: c }}
        >
          {selected && <Check aria-hidden="true" className="h-4 w-4 drop-shadow" />}
        </button>
      );
    })}
  </div>
);

export const CategoriesModal: React.FC<Props> = ({ isOpen, onClose }) => {
  const { categories, refreshCategories, showToast } = useTimeFlow();
  const confirm = useConfirm();
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editName, setEditName] = useState('');
  const [editColor, setEditColor] = useState(COLOR_PALETTE[0]);

  const [newName, setNewName] = useState('');
  const [newColor, setNewColor] = useState(COLOR_PALETTE[0]);
  const [loading, setLoading] = useState(false);

  if (!isOpen) return null;

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    setLoading(true);
    try {
      await api.createCategory({
        name: newName.trim(),
        color: newColor,
      });
      await refreshCategories();
      setNewName('');
      showToast('Custom category created', 'success');
    } catch (err: any) {
      showToast(err.message || 'Failed to create category', 'error');
    } finally {
      setLoading(false);
    }
  };

  const handleUpdate = async (id: string) => {
    if (!editName.trim()) return;
    setLoading(true);
    try {
      await api.updateCategory(id, {
        name: editName.trim(),
        color: editColor,
      });
      await refreshCategories();
      setEditingId(null);
      showToast('Category updated', 'success');
    } catch (err: any) {
      showToast(err.message || 'Failed to update category', 'error');
    } finally {
      setLoading(false);
    }
  };

  const handleDelete = async (id: string, name: string) => {
    if (categories.length <= 1) {
      showToast('You must have at least one category', 'warning');
      return;
    }
    const ok = await confirm({
      title: 'Delete this category?',
      message: `"${name}" will be removed. Tasks and timetable blocks that use it keep working but lose this label.`,
      confirmLabel: 'Delete category',
      tone: 'danger',
    });
    if (!ok) return;

    setLoading(true);
    try {
      await api.deleteCategory(id);
      await refreshCategories();
      showToast('Category deleted', 'success');
    } catch (err: any) {
      showToast(err.message || 'Failed to delete category', 'error');
    } finally {
      setLoading(false);
    }
  };

  return (
    <Dialog
      open
      onClose={onClose}
      size="md"
      icon={<Tag />}
      title="Custom categories"
      description="Customize your productivity categories, colors, and labels."
      footer={<Button onClick={onClose}>Done</Button>}
    >
      <div className="space-y-4">
        {/* Create new category */}
        <form onSubmit={handleCreate} aria-label="Add a category" className="space-y-3 rounded-card border border-line bg-surface-sunken/60 p-3">
          <div className="flex items-end gap-2">
            <Field label="New category name" className="flex-1">
              <Input value={newName} onChange={e => setNewName(e.target.value)} placeholder="e.g. Freelancing" />
            </Field>
            <Button type="submit" loading={loading} disabled={!newName.trim()} leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}>
              Add
            </Button>
          </div>

          <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
            <span className="text-sm font-medium text-ink-soft">Color</span>
            <ColorSwatches label="New category color" value={newColor} onChange={setNewColor} />
          </div>
        </form>

        {/* Existing categories */}
        <ul aria-label="Your categories" className="space-y-2">
          {categories.map(cat => {
            const isEditing = editingId === cat.id;
            return (
              <li key={cat.id} className="flex items-center justify-between gap-2 rounded-card border border-line bg-surface p-2.5">
                {isEditing ? (
                  <div className="min-w-0 flex-1 space-y-2 pr-1">
                    <Field label="Category name" hideLabel>
                      <Input size="sm" value={editName} onChange={e => setEditName(e.target.value)} />
                    </Field>
                    <ColorSwatches label="Category color" value={editColor} onChange={setEditColor} />
                  </div>
                ) : (
                  <div className="flex min-w-0 items-center gap-2.5">
                    <span aria-hidden="true" className="h-3.5 w-3.5 shrink-0 rounded-full" style={{ backgroundColor: cat.color }} />
                    <span className="break-words text-sm font-medium text-ink">{cat.name}</span>
                  </div>
                )}

                <div className="flex shrink-0 items-center gap-1 self-start sm:self-center">
                  {isEditing ? (
                    <>
                      <IconButton label={`Save ${editName || cat.name}`} size="sm" variant="subtle" icon={<Check aria-hidden="true" className="h-4 w-4" />} onClick={() => handleUpdate(cat.id)} />
                      <IconButton label="Cancel editing" size="sm" icon={<X aria-hidden="true" className="h-4 w-4" />} onClick={() => setEditingId(null)} />
                    </>
                  ) : (
                    <>
                      <IconButton
                        label={`Edit ${cat.name}`}
                        size="sm"
                        icon={<Edit2 aria-hidden="true" className="h-4 w-4" />}
                        onClick={() => {
                          setEditingId(cat.id);
                          setEditName(cat.name);
                          setEditColor(cat.color);
                        }}
                      />
                      <IconButton label={`Delete ${cat.name}`} size="sm" variant="ghost-danger" icon={<Trash2 aria-hidden="true" className="h-4 w-4" />} onClick={() => handleDelete(cat.id, cat.name)} />
                    </>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      </div>
    </Dialog>
  );
};
