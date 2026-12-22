import { describe, expect, it } from 'vitest';
import { movable, parentCandidates, planGroup } from './bulk';
import type { Task } from './types';

function task(id: string, over: Partial<Task> = {}): Task {
	return {
		id,
		created_at: '',
		updated_at: '',
		deleted_at: '',
		project_id: 'inbox',
		assignee_id: '',
		parent_id: '',
		title: id,
		description: '',
		priority: 4,
		due_date: '',
		due_time: '',
		timezone: 'Europe/Paris',
		rrule: '',
		recurrence_mode: 'fixed',
		status: 'open',
		raw_input: '',
		position: 'a0',
		completed_at: '',
		catch_up: false,
		...over
	};
}

describe('bulk actions', () => {
	const parent = task('P', { project_id: 'home', position: 'a1' });
	const existingChild = task('C', { parent_id: 'P', project_id: 'home', position: 'a0' });
	const a = task('A', { position: 'a2' });
	const b = task('B', { position: 'a3' });
	const withKids = task('K', { position: 'a4' });
	const kid = task('k1', { parent_id: 'K' });
	const all = [parent, existingChild, a, b, withKids, kid];

	it('groups under a selected task, after its subtasks, in its project', () => {
		const plan = planGroup([a, parent, b], parent, all);
		expect(plan.blocked).toEqual([]);
		expect(plan.updates.map((u) => u.id)).toEqual(['A', 'B']);
		expect(
			plan.updates.every((u) => u.patch.parent_id === 'P' && u.patch.project_id === 'home')
		).toBe(true);
		const [pa, pb] = plan.updates.map((u) => u.patch.position);
		expect(pa > 'a0' && pb > pa).toBe(true);
	});

	it('keeps one level: a task with subtasks cannot be grouped under another', () => {
		const plan = planGroup([a, withKids], parent, all);
		expect(plan.blocked.map((t) => t.id)).toEqual(['K']);
		expect(plan.updates.map((u) => u.id)).toEqual(['A']);
		// Already a subtask of the parent: nothing to do.
		expect(planGroup([existingChild], parent, all).updates).toEqual([]);
	});

	it('offers top-level tasks as parents and moves top-level tasks only', () => {
		expect(parentCandidates([a, kid, parent]).map((t) => t.id)).toEqual(['A', 'P']);
		expect(movable([a, kid, withKids]).map((t) => t.id)).toEqual(['A', 'K']);
	});
});
