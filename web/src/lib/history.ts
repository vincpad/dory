// Completed tasks (« Terminées ») and the trash (« Corbeille »).
import { addDays, DEFAULT_TIMEZONE, formatLongDate, todayIn } from './dates.ts';
import type { Task } from './types.ts';

export interface DoneDay {
	/** Local completion day, YYYY-MM-DD. */
	date: string;
	title: string;
	tasks: Task[];
}

/** PocketBase datetime ("2026-12-19 14:51:34.794Z") to a Date. */
function parseDateTime(value: string): Date {
	return new Date(value.replace(' ', 'T'));
}

/** Local day of a completion in the task's time zone. */
export function completionDay(task: Task): string {
	return todayIn(parseDateTime(task.completed_at), task.timezone || DEFAULT_TIMEZONE);
}

/**
 * Completed tasks, most recent first, grouped by completion day. `inScope`
 * filters by space (and drops tasks of projects no longer shown).
 */
export function doneDays(tasks: Task[], today: string, inScope: (t: Task) => boolean): DoneDay[] {
	const done = tasks
		.filter((t) => t.status === 'done' && !t.deleted_at && t.completed_at && inScope(t))
		.sort((a, b) => (a.completed_at < b.completed_at ? 1 : -1));
	const days: DoneDay[] = [];
	for (const task of done) {
		const date = completionDay(task);
		let day = days.at(-1);
		if (!day || day.date !== date) {
			const long = formatLongDate(date);
			const title =
				date === today
					? `Aujourd'hui · ${long}`
					: date === addDays(today, -1)
						? `Hier · ${long}`
						: long;
			day = { date, title, tasks: [] };
			days.push(day);
		}
		day.tasks.push(task);
	}
	return days;
}

export interface TrashItem {
	task: Task;
	/** Subtasks deleted with it (same deletion time), restored with it. */
	children: Task[];
	/** Its parent, when still in the trash: restored too, or the task would stay hidden. */
	parent?: Task;
}

/** Tasks to un-delete for [item], parent first. */
export function restoreSet(item: TrashItem): Task[] {
	return [...(item.parent ? [item.parent] : []), item.task, ...item.children];
}

/** Deleted tasks as restorable items: a task and the subtasks deleted with it. */
export function trashItems(deleted: Task[]): TrashItem[] {
	const byId = new Map(deleted.map((t) => [t.id, t]));
	// A subtask is listed under its parent only when deleted with it (same time).
	const withParent = (t: Task) => byId.get(t.parent_id)?.deleted_at === t.deleted_at;
	return deleted
		.filter((t) => !t.parent_id || !withParent(t))
		.sort((a, b) => (a.deleted_at < b.deleted_at ? 1 : -1))
		.map((task) => ({
			task,
			children: deleted.filter((c) => c.parent_id === task.id && c.deleted_at === task.deleted_at),
			parent: byId.get(task.parent_id)
		}));
}

/** « 0 o », « 512 o », « 1,2 Ko », « 3,4 Mo ». */
export function formatBytes(bytes: number): string {
	const units = ['o', 'Ko', 'Mo', 'Go'];
	let value = bytes;
	let unit = 0;
	while (value >= 1024 && unit < units.length - 1) {
		value /= 1024;
		unit++;
	}
	const text =
		unit === 0 ? String(value) : value.toLocaleString('fr-FR', { maximumFractionDigits: 1 });
	return `${text} ${units[unit]}`;
}
