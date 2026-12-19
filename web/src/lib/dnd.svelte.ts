// Shared drag & drop state for manual ordering (HTML5 DnD).
import type { Task } from './types';

export const dnd = $state<{ dragging: Task | null; overId: string; placement: 'before' | 'after' }>(
	{
		dragging: null,
		overId: '',
		placement: 'before'
	}
);

export function resetDnd() {
	dnd.dragging = null;
	dnd.overId = '';
}

/** Items can only be reordered among siblings (same project and parent). */
export function sameLevel(a: Task, b: Task): boolean {
	return a.project_id === b.project_id && a.parent_id === b.parent_id;
}
