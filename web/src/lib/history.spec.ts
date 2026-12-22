import { describe, expect, it } from 'vitest';
import { doneDays, formatBytes, restoreSet, trashItems } from './history';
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

describe('completed tasks', () => {
	it('groups by local completion day, most recent first', () => {
		const tasks = [
			task('a', { status: 'done', completed_at: '2026-12-19 09:00:00.000Z' }),
			// 23:30 UTC on the 18th is the 19th in Paris.
			task('b', { status: 'done', completed_at: '2026-12-18 23:30:00.000Z' }),
			task('c', { status: 'done', completed_at: '2026-12-18 10:00:00.000Z' }),
			task('open'),
			task('gone', { status: 'done', completed_at: '2026-12-19 08:00:00.000Z', deleted_at: 'x' }),
			task('other space', {
				status: 'done',
				completed_at: '2026-12-19 08:00:00.000Z',
				project_id: 'pro'
			})
		];
		const days = doneDays(tasks, '2026-12-19', (t) => t.project_id === 'inbox');
		expect(days.map((d) => [d.date, d.tasks.map((t) => t.id)])).toEqual([
			['2026-12-19', ['a', 'b']],
			['2026-12-18', ['c']]
		]);
		expect(days[0].title.startsWith("Aujourd'hui")).toBe(true);
		expect(days[1].title.startsWith('Hier')).toBe(true);
	});
});

describe('trash', () => {
	it('restores a task with the subtasks deleted with it', () => {
		const parent = task('P', { deleted_at: '2026-12-19 10:00:00.000Z' });
		const sub = task('S', { parent_id: 'P', deleted_at: '2026-12-19 10:00:00.000Z' });
		const earlier = task('E', { parent_id: 'P', deleted_at: '2026-12-18 10:00:00.000Z' });
		const lone = task('L', { parent_id: 'live', deleted_at: '2026-12-17 10:00:00.000Z' });
		const items = trashItems([lone, sub, parent, earlier]);
		expect(items.map((i) => [i.task.id, i.children.map((c) => c.id)])).toEqual([
			['P', ['S']],
			['E', []],
			['L', []]
		]);
		// E was deleted before its parent: restoring it brings the parent back too.
		expect(restoreSet(items[1]).map((t) => t.id)).toEqual(['P', 'E']);
		expect(restoreSet(items[0]).map((t) => t.id)).toEqual(['P', 'S']);
	});

	it('formats sizes in French', () => {
		expect(formatBytes(0)).toBe('0 o');
		expect(formatBytes(512)).toBe('512 o');
		expect(formatBytes(1536)).toBe('1,5 Ko');
		expect(formatBytes(3.4 * 1024 * 1024)).toBe('3,4 Mo');
	});
});
