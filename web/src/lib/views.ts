// Builds the task lists of each view: selection, sorting and grouping
// (docs/SPECS.md § Tri). Pure functions, unit-tested with a frozen "today".
import { formatDayHeading, isOverdue } from './dates';
import { compareKeys } from './order';
import type {
	GroupBy,
	Label,
	Project,
	SortBy,
	Task,
	TaskLabel,
	User,
	ViewName,
	ViewPrefs
} from './types';
import { t } from './i18n/fr';

export interface Progress {
	done: number;
	total: number;
}

export interface TaskRow {
	task: Task;
	/** Subtasks (project view only), sorted manually. */
	children: Task[];
	/** Set when the subtask is listed on its own (Today / Upcoming). */
	parentTitle?: string;
	progress?: Progress;
}

export interface Section {
	key: string;
	title: string;
	rows: TaskRow[];
}

export interface ViewContext {
	today: string;
	tasks: Task[];
	projects: Map<string, Project>;
	/** project id -> space id, for the current user. */
	projectSpace: Map<string, string>;
	spaceNames: Map<string, string>;
	/** Space ids in display order. */
	spaceOrder: string[];
	users: Map<string, User>;
	labels: Map<string, Label>;
	taskLabels: TaskLabel[];
	/** Restrict to one space ("" = all). */
	spaceFilter: string;
	/** Project id for the project view. */
	projectId?: string;
}

export const DEFAULT_PREFS: Record<ViewName, ViewPrefs> = {
	today: { sort: 'default', group: 'none' },
	upcoming: { sort: 'default', group: 'day' },
	project: { sort: 'manual', group: 'none' },
	// Every open task of the filtered space(s), dated or not, by project.
	all: { sort: 'manual', group: 'project' }
};

// ---------------------------------------------------------------------------
// Comparators

const byId = (a: Task, b: Task) => compareKeys(a.id, b.id);
const byManual = (a: Task, b: Task) => compareKeys(a.position, b.position) || byId(a, b);

/**
 * Default order of Today (and of each day of Upcoming): overdue first (oldest
 * first), then tasks with a time in chronological order, then tasks without a
 * time by priority P1 → P4, manual order as the last criterion.
 */
export function compareDefault(today: string) {
	return (a: Task, b: Task): number => {
		const oa = isOverdue(a.due_date, today);
		const ob = isOverdue(b.due_date, today);
		if (oa !== ob) return oa ? -1 : 1;
		if (oa && ob && a.due_date !== b.due_date) return compareKeys(a.due_date, b.due_date);
		const ta = a.due_time !== '';
		const tb = b.due_time !== '';
		if (ta !== tb) return ta ? -1 : 1;
		if (ta && tb && a.due_time !== b.due_time) return compareKeys(a.due_time, b.due_time);
		return a.priority - b.priority || byManual(a, b);
	};
}

/** By due date then time; undated tasks last; timed before untimed on a day. */
function compareDue(a: Task, b: Task): number {
	if (a.due_date !== b.due_date) {
		if (!a.due_date) return 1;
		if (!b.due_date) return -1;
		return compareKeys(a.due_date, b.due_date);
	}
	if (a.due_time !== b.due_time) {
		if (!a.due_time) return 1;
		if (!b.due_time) return -1;
		return compareKeys(a.due_time, b.due_time);
	}
	return byManual(a, b);
}

export function comparator(sort: SortBy, today: string): (a: Task, b: Task) => number {
	switch (sort) {
		case 'due':
			return compareDue;
		case 'priority':
			return (a, b) => a.priority - b.priority || compareDefault(today)(a, b);
		case 'created':
			return (a, b) => compareKeys(a.created_at, b.created_at) || byManual(a, b);
		case 'manual':
			return byManual;
		default:
			return compareDefault(today);
	}
}

// ---------------------------------------------------------------------------
// Selection

const isLive = (task: Task) => !task.deleted_at;
const isActive = (task: Task) => isLive(task) && task.status !== 'done';

function inSpace(task: Task, ctx: ViewContext): boolean {
	return !ctx.spaceFilter || ctx.projectSpace.get(task.project_id) === ctx.spaceFilter;
}

/** Done/total of the live subtasks of each parent. */
export function progressByParent(tasks: Task[]): Map<string, Progress> {
	const out = new Map<string, Progress>();
	for (const task of tasks) {
		if (!task.parent_id || !isLive(task)) continue;
		const p = out.get(task.parent_id) ?? { done: 0, total: 0 };
		p.total++;
		if (task.status === 'done') p.done++;
		out.set(task.parent_id, p);
	}
	return out;
}

function select(view: ViewName, ctx: ViewContext): Task[] {
	// An archived project keeps its tasks out of every view but its own.
	const visible = ctx.tasks.filter(
		(task) =>
			isActive(task) &&
			inSpace(task, ctx) &&
			(view === 'project' || !ctx.projects.get(task.project_id)?.archived)
	);
	switch (view) {
		case 'today':
			return visible.filter((task) => task.due_date !== '' && task.due_date <= ctx.today);
		case 'upcoming':
			return visible.filter((task) => task.due_date > ctx.today);
		case 'project':
			return visible.filter((task) => task.project_id === ctx.projectId && !task.parent_id);
		case 'all':
			return visible.filter((task) => !task.parent_id);
	}
}

// ---------------------------------------------------------------------------
// Grouping

interface Group {
	key: string;
	title: string;
	order: string;
}

function groupsOf(task: Task, group: GroupBy, ctx: ViewContext): Group[] {
	switch (group) {
		case 'day':
			if (!task.due_date) return [{ key: '', title: t.views.noDate, order: '\uffff' }];
			return [
				{
					key: task.due_date,
					title: formatDayHeading(task.due_date, ctx.today),
					order: task.due_date
				}
			];
		case 'project': {
			const project = ctx.projects.get(task.project_id);
			const space = ctx.projectSpace.get(task.project_id) ?? '';
			const spaceRank = String(ctx.spaceOrder.indexOf(space)).padStart(3, '0');
			const inboxRank = project?.is_inbox ? '0' : '1';
			return [
				{
					key: task.project_id,
					title: projectTitle(project, space, ctx),
					order: `${spaceRank}|${inboxRank}|${project?.position ?? ''}|${project?.name ?? ''}`
				}
			];
		}
		case 'space': {
			const space = ctx.projectSpace.get(task.project_id) ?? '';
			const rank = ctx.spaceOrder.indexOf(space);
			return [
				{
					key: space,
					title: ctx.spaceNames.get(space) ?? t.common.unknown,
					order: String(rank < 0 ? 999 : rank).padStart(3, '0')
				}
			];
		}
		case 'priority':
			return [
				{ key: `p${task.priority}`, title: `P${task.priority}`, order: String(task.priority) }
			];
		case 'label': {
			const labels = ctx.taskLabels
				.filter((tl) => tl.task_id === task.id && !tl.deleted_at)
				.map((tl) => ctx.labels.get(tl.label_id))
				.filter((l): l is Label => !!l && !l.deleted_at);
			if (labels.length === 0) return [{ key: '', title: t.views.noLabel, order: '￿' }];
			return labels.map((l) => ({ key: l.id, title: l.name, order: l.name.toLowerCase() }));
		}
		case 'assignee': {
			if (!task.assignee_id) return [{ key: '', title: t.views.unassigned, order: '￿' }];
			const name = ctx.users.get(task.assignee_id)?.name || t.common.unknown;
			return [{ key: task.assignee_id, title: name, order: name.toLowerCase() }];
		}
		default:
			return [{ key: '', title: '', order: '' }];
	}
}

function projectTitle(project: Project | undefined, spaceId: string, ctx: ViewContext): string {
	if (!project) return t.common.unknown;
	if (!project.is_inbox) return project.name;
	// Inboxes share a name: qualify them with their space.
	return `${project.name} · ${ctx.spaceNames.get(spaceId) ?? ''}`;
}

// ---------------------------------------------------------------------------
// Entry point

export function buildView(
	view: ViewName,
	ctx: ViewContext,
	prefs: ViewPrefs = DEFAULT_PREFS[view]
): Section[] {
	const selected = select(view, ctx);
	const compare = comparator(prefs.sort, ctx.today);
	const progress = progressByParent(ctx.tasks);
	const titles = new Map(ctx.tasks.map((task) => [task.id, task.title]));

	// Project and All views nest subtasks under their parent; Today and
	// Upcoming list dated subtasks on their own.
	const nested = view === 'project' || view === 'all';
	const children = new Map<string, Task[]>();
	if (nested) {
		for (const task of ctx.tasks) {
			if (!task.parent_id || !isLive(task)) continue;
			const list = children.get(task.parent_id) ?? [];
			list.push(task);
			children.set(task.parent_id, list);
		}
		for (const list of children.values()) list.sort(byManual);
	}

	const toRow = (task: Task): TaskRow => ({
		task,
		children: children.get(task.id) ?? [],
		parentTitle: !nested && task.parent_id ? titles.get(task.parent_id) : undefined,
		progress: progress.get(task.id)
	});

	// Today without explicit grouping: split overdue / today for readability.
	if (view === 'today' && prefs.group === 'none') {
		const sorted = [...selected].sort(compare);
		const overdue = sorted.filter((task) => isOverdue(task.due_date, ctx.today));
		const current = sorted.filter((task) => !isOverdue(task.due_date, ctx.today));
		const sections: Section[] = [];
		if (overdue.length)
			sections.push({ key: 'overdue', title: t.views.overdue, rows: overdue.map(toRow) });
		if (current.length)
			sections.push({ key: 'today', title: t.views.today, rows: current.map(toRow) });
		return sections;
	}

	const groups = new Map<string, Group & { tasks: Task[] }>();
	for (const task of selected) {
		for (const g of groupsOf(task, prefs.group, ctx)) {
			const existing = groups.get(g.key) ?? { ...g, tasks: [] };
			existing.tasks.push(task);
			groups.set(g.key, existing);
		}
	}
	return [...groups.values()]
		.sort((a, b) => compareKeys(a.order, b.order))
		.map((g) => ({ key: g.key, title: g.title, rows: g.tasks.sort(compare).map(toRow) }));
}
