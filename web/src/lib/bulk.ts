// Actions on a selection of tasks: grouping under one task (one level of
// subtasks, as the server enforces) and moving to another project.
import { keysBetween } from './order.ts';
import type { Task } from './types.ts';

export interface GroupPlan {
	/** Patches by task id: new parent, project and position. */
	updates: { id: string; patch: Pick<Task, 'parent_id' | 'project_id' | 'position'> }[];
	/** Tasks that cannot become subtasks (they already have some). */
	blocked: Task[];
}

/**
 * Puts the selected tasks under `parent` (selected or newly created), after
 * its current subtasks, in the given order. `tasks` is every live task.
 */
export function planGroup(selected: Task[], parent: Task, tasks: Task[]): GroupPlan {
	const others = selected.filter((t) => t.id !== parent.id && t.parent_id !== parent.id);
	const hasChildren = (t: Task) => tasks.some((c) => c.parent_id === t.id && !c.deleted_at);
	const blocked = others.filter(hasChildren);
	const moving = others.filter((t) => !hasChildren(t));
	const existing = tasks
		.filter((c) => c.parent_id === parent.id && !c.deleted_at)
		.map((c) => c.position)
		.sort();
	const keys = keysBetween(existing.at(-1) ?? null, null, moving.length);
	return {
		updates: moving.map((t, i) => ({
			id: t.id,
			patch: { parent_id: parent.id, project_id: parent.project_id, position: keys[i] }
		})),
		blocked
	};
}

/** Tasks a parent can be chosen from: selected top-level tasks. */
export function parentCandidates(selected: Task[]): Task[] {
	return selected.filter((t) => !t.parent_id);
}

/**
 * Moving to another project: top-level tasks move (their subtasks follow on
 * the server); a selected subtask whose parent is not selected stays with
 * its parent.
 */
export function movable(selected: Task[]): Task[] {
	return selected.filter((t) => !t.parent_id);
}
