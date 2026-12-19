import { describe, expect, it } from 'vitest';
import { addDays, formatDue, formatLongDate, todayIn } from './dates';
import type { Label, Project, Task, TaskLabel, User } from './types';
import { buildView, compareDefault, progressByParent, type ViewContext } from './views';

// Frozen "now" (CLAUDE.md): 2026-12-19T10:00 Europe/Paris.
const NOW = new Date('2026-12-19T09:00:00Z');
const TODAY = '2026-12-19';

let seq = 0;
function task(over: Partial<Task>): Task {
	seq++;
	return {
		id: `t${String(seq).padStart(3, '0')}`,
		created_at: `2026-12-01 00:00:${String(seq).padStart(2, '0')}.000Z`,
		updated_at: '',
		deleted_at: '',
		project_id: 'inbox',
		assignee_id: '',
		parent_id: '',
		title: `task ${seq}`,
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

function project(id: string, name: string, over: Partial<Project> = {}): Project {
	return {
		id,
		name,
		created_at: '',
		updated_at: '',
		deleted_at: '',
		owner_id: 'me',
		color: '',
		is_inbox: false,
		position: 'a1',
		archived: false,
		...over
	};
}

function ctx(tasks: Task[], over: Partial<ViewContext> = {}): ViewContext {
	return {
		today: TODAY,
		tasks,
		projects: new Map([
			['inbox', project('inbox', 'Boîte de réception', { is_inbox: true, position: 'a0' })],
			['home', project('home', 'Maison')],
			['work', project('work', 'Client')]
		]),
		projectSpace: new Map([
			['inbox', 'perso'],
			['home', 'perso'],
			['work', 'pro']
		]),
		spaceNames: new Map([
			['pro', 'Pro'],
			['perso', 'Perso']
		]),
		spaceOrder: ['pro', 'perso'],
		users: new Map<string, User>([['bob', { id: 'bob', name: 'Bob' }]]),
		labels: new Map<string, Label>(),
		taskLabels: [],
		spaceFilter: '',
		...over
	};
}

const titles = (rows: { task: Task }[]) => rows.map((r) => r.task.title);

describe('dates', () => {
	it('computes today in the timezone, not in UTC', () => {
		expect(todayIn(NOW)).toBe(TODAY);
		// 23:30 UTC on the 19th is already the 20th in Paris.
		expect(todayIn(new Date('2026-12-19T23:30:00Z'))).toBe('2026-12-20');
	});

	it('adds calendar days across DST changes and month ends', () => {
		expect(addDays('2026-03-28', 1)).toBe('2026-03-29');
		expect(addDays('2026-03-29', 1)).toBe('2026-03-30');
		expect(addDays('2026-10-25', 1)).toBe('2026-10-26');
		expect(addDays('2026-12-31', 1)).toBe('2027-01-01');
		expect(addDays('2028-02-28', 1)).toBe('2028-02-29');
	});

	it('formats relative French labels', () => {
		expect(formatDue(TODAY, TODAY)).toBe("Aujourd'hui");
		expect(formatDue('2026-12-20', TODAY)).toBe('Demain');
		expect(formatDue('2026-12-18', TODAY)).toBe('Hier');
		expect(formatDue('2026-12-22', TODAY)).toBe('mar. 22 déc.');
		expect(formatLongDate(TODAY)).toBe('Samedi 19 décembre');
	});
});

describe('Today view', () => {
	it('lists overdue first, then timed tasks chronologically, then untimed by priority then manual order', () => {
		const tasks = [
			task({ title: 'untimed P4 b', due_date: TODAY, position: 'a2' }),
			task({ title: 'timed 14:00', due_date: TODAY, due_time: '14:00' }),
			task({ title: 'overdue recent', due_date: '2026-12-18', priority: 1 }),
			task({ title: 'untimed P1', due_date: TODAY, priority: 1 }),
			task({ title: 'timed 09:30', due_date: TODAY, due_time: '09:30', priority: 4 }),
			task({ title: 'untimed P4 a', due_date: TODAY, position: 'a1' }),
			task({ title: 'overdue old', due_date: '2026-12-10', priority: 4 }),
			task({ title: 'tomorrow', due_date: '2026-12-20' }),
			task({ title: 'no date' }),
			task({ title: 'done', due_date: TODAY, status: 'done' }),
			task({ title: 'deleted', due_date: TODAY, deleted_at: '2026-12-19 08:00:00.000Z' })
		];
		const sections = buildView('today', ctx(tasks));
		expect(sections.map((s) => s.title)).toEqual(['En retard', "Aujourd'hui"]);
		expect(titles(sections[0].rows)).toEqual(['overdue old', 'overdue recent']);
		expect(titles(sections[1].rows)).toEqual([
			'timed 09:30',
			'timed 14:00',
			'untimed P1',
			'untimed P4 a',
			'untimed P4 b'
		]);
	});

	it('shows a dated subtask on its own with its parent title', () => {
		const parent = task({ title: 'Courses' });
		const sub = task({ title: 'Pain', parent_id: parent.id, due_date: TODAY });
		const [section] = buildView('today', ctx([parent, sub]));
		expect(section.rows).toHaveLength(1);
		expect(section.rows[0].parentTitle).toBe('Courses');
	});

	it('filters by space', () => {
		const tasks = [
			task({ title: 'perso', due_date: TODAY, project_id: 'home' }),
			task({ title: 'pro', due_date: TODAY, project_id: 'work' })
		];
		const [section] = buildView('today', ctx(tasks, { spaceFilter: 'pro' }));
		expect(titles(section.rows)).toEqual(['pro']);
	});

	it('equal times fall back to priority then manual order', () => {
		const a = task({ due_date: TODAY, due_time: '09:00', priority: 3, position: 'a0' });
		const b = task({ due_date: TODAY, due_time: '09:00', priority: 2, position: 'a5' });
		expect([a, b].sort(compareDefault(TODAY))[0]).toBe(b);
	});
});

describe('Upcoming view', () => {
	it('groups by day in date order, with the Today order inside each day', () => {
		const tasks = [
			task({ title: 'd2 untimed', due_date: '2026-12-21' }),
			task({ title: 'd1 untimed P2', due_date: '2026-12-20', priority: 2 }),
			task({ title: 'd1 08:00', due_date: '2026-12-20', due_time: '08:00' }),
			task({ title: 'today', due_date: TODAY })
		];
		const sections = buildView('upcoming', ctx(tasks));
		expect(sections.map((s) => s.title)).toEqual([
			'Demain · Dimanche 20 décembre',
			'Lundi 21 décembre'
		]);
		expect(titles(sections[0].rows)).toEqual(['d1 08:00', 'd1 untimed P2']);
	});
});

describe('Project view', () => {
	it('uses manual order, nests subtasks and computes progress', () => {
		const p1 = task({ title: 'second', project_id: 'home', position: 'a1' });
		const p2 = task({ title: 'first', project_id: 'home', position: 'a0V' });
		const subs = [
			task({ title: 's2', project_id: 'home', parent_id: p1.id, position: 'a1' }),
			task({ title: 's1', project_id: 'home', parent_id: p1.id, position: 'a0', status: 'done' }),
			task({ title: 's3', project_id: 'home', parent_id: p1.id, position: 'a2' })
		];
		const other = task({ title: 'other project', project_id: 'work' });
		const [section] = buildView('project', ctx([p1, p2, ...subs, other], { projectId: 'home' }));
		expect(titles(section.rows)).toEqual(['first', 'second']);
		const second = section.rows[1];
		expect(second.children.map((c) => c.title)).toEqual(['s1', 's2', 's3']);
		expect(second.progress).toEqual({ done: 1, total: 3 });
	});

	it('archived project: its tasks leave the other views but stay in its own', () => {
		const tasks = [
			task({ title: 'archived', project_id: 'home', due_date: TODAY }),
			task({ title: 'live', project_id: 'work', due_date: TODAY })
		];
		const projects = new Map([
			['home', project('home', 'Maison', { archived: true })],
			['work', project('work', 'Client')]
		]);
		const [today] = buildView('today', ctx(tasks, { projects }));
		expect(titles(today.rows)).toEqual(['live']);
		const all = buildView('all', ctx(tasks, { projects })).flatMap((s) => titles(s.rows));
		expect(all).toEqual(['live']);
		const [own] = buildView('project', ctx(tasks, { projects, projectId: 'home' }));
		expect(titles(own.rows)).toEqual(['archived']);
	});

	it('hides completed top-level tasks', () => {
		const tasks = [
			task({ title: 'open', project_id: 'home' }),
			task({ title: 'done', project_id: 'home', status: 'done' })
		];
		const [section] = buildView('project', ctx(tasks, { projectId: 'home' }));
		expect(titles(section.rows)).toEqual(['open']);
	});
});

describe('sort and group options', () => {
	const tasks = () => [
		task({
			title: 'P3 home',
			due_date: TODAY,
			priority: 3,
			project_id: 'home',
			created_at: '2026-12-03'
		}),
		task({
			title: 'P1 work',
			due_date: TODAY,
			priority: 1,
			project_id: 'work',
			created_at: '2026-12-02',
			assignee_id: 'bob'
		}),
		task({
			title: 'P2 inbox',
			due_date: TODAY,
			priority: 2,
			project_id: 'inbox',
			created_at: '2026-12-01'
		})
	];

	it('sorts by creation date', () => {
		const [section] = buildView('today', ctx(tasks()), { sort: 'created', group: 'none' });
		expect(titles(section.rows)).toEqual(['P2 inbox', 'P1 work', 'P3 home']);
	});

	it('groups by project: spaces in order, inbox first within a space', () => {
		const sections = buildView('today', ctx(tasks()), { sort: 'default', group: 'project' });
		expect(sections.map((s) => s.title)).toEqual([
			'Client',
			'Boîte de réception · Perso',
			'Maison'
		]);
	});

	it('groups by priority', () => {
		const sections = buildView('today', ctx(tasks()), { sort: 'default', group: 'priority' });
		expect(sections.map((s) => s.title)).toEqual(['P1', 'P2', 'P3']);
	});

	it('groups by space', () => {
		const sections = buildView('today', ctx(tasks()), { sort: 'default', group: 'space' });
		expect(sections.map((s) => s.title)).toEqual(['Pro', 'Perso']);
	});

	it('groups by assignee, unassigned last', () => {
		const sections = buildView('today', ctx(tasks()), { sort: 'default', group: 'assignee' });
		expect(sections.map((s) => s.title)).toEqual(['Bob', 'Non assignée']);
	});

	it('groups by label: a task appears under each of its labels', () => {
		const list = tasks();
		const labels = new Map<string, Label>([
			[
				'l1',
				{
					id: 'l1',
					name: 'urgent',
					color: '',
					user_id: 'me',
					created_at: '',
					updated_at: '',
					deleted_at: ''
				}
			],
			[
				'l2',
				{
					id: 'l2',
					name: 'appel',
					color: '',
					user_id: 'me',
					created_at: '',
					updated_at: '',
					deleted_at: ''
				}
			]
		]);
		const link = (task_id: string, label_id: string): TaskLabel => ({
			id: task_id + label_id,
			task_id,
			label_id,
			user_id: 'me',
			created_at: '',
			updated_at: '',
			deleted_at: ''
		});
		const sections = buildView(
			'today',
			ctx(list, { labels, taskLabels: [link(list[0].id, 'l1'), link(list[0].id, 'l2')] }),
			{
				sort: 'default',
				group: 'label'
			}
		);
		expect(sections.map((s) => s.title)).toEqual(['appel', 'urgent', 'Sans label']);
		expect(sections[2].rows).toHaveLength(2);
	});
});

describe('progressByParent', () => {
	it('ignores deleted subtasks', () => {
		const parent = task({});
		const progress = progressByParent([
			parent,
			task({ parent_id: parent.id, status: 'done' }),
			task({ parent_id: parent.id, deleted_at: 'x' })
		]);
		expect(progress.get(parent.id)).toEqual({ done: 1, total: 1 });
	});
});

describe('All tasks view', () => {
	const tasks = () => {
		const parent = task({ title: 'Courses', project_id: 'home', position: 'a1' });
		return [
			task({ title: 'Undated perso', project_id: 'inbox', position: 'a0' }),
			parent,
			task({ title: 'Pain', project_id: 'home', parent_id: parent.id, due_date: TODAY }),
			task({ title: 'Dated pro', project_id: 'work', due_date: '2027-01-15' }),
			task({ title: 'Overdue pro', project_id: 'work', due_date: '2026-12-01', position: 'a5' }),
			task({ title: 'Done', project_id: 'work', status: 'done' }),
			task({ title: 'Deleted', project_id: 'inbox', deleted_at: 'x' })
		];
	};

	it('lists every open task, dated or not, grouped by project with nested subtasks', () => {
		const sections = buildView('all', ctx(tasks()));
		expect(sections.map((s) => s.title)).toEqual([
			'Client',
			'Boîte de réception · Perso',
			'Maison'
		]);
		expect(titles(sections[0].rows)).toEqual(['Dated pro', 'Overdue pro']);
		expect(titles(sections[1].rows)).toEqual(['Undated perso']);
		const courses = sections[2].rows[0];
		expect(courses.task.title).toBe('Courses');
		expect(courses.children.map((c) => c.title)).toEqual(['Pain']);
		expect(courses.parentTitle).toBeUndefined();
	});

	it('shows only the Pro tasks, only the Perso tasks, or all of them', () => {
		const all = (spaceFilter: string) =>
			buildView('all', ctx(tasks(), { spaceFilter }))
				.flatMap((s) => titles(s.rows))
				.sort();
		expect(all('pro')).toEqual(['Dated pro', 'Overdue pro']);
		expect(all('perso')).toEqual(['Courses', 'Undated perso']);
		expect(all('')).toEqual(['Courses', 'Dated pro', 'Overdue pro', 'Undated perso']);
	});

	it('groups undated tasks under "Sans date", last', () => {
		const sections = buildView('all', ctx(tasks()), { sort: 'default', group: 'day' });
		expect(sections.map((s) => s.title).at(-1)).toBe('Sans date');
		expect(titles(sections.at(-1)!.rows).sort()).toEqual(['Courses', 'Undated perso']);
	});
});
