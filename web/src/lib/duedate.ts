// Date field logic (shortcuts, calendar grid, time typing), the same choices
// as the Android date panel. Dates are local "YYYY-MM-DD" strings.
import { addDays } from './dates.ts';

export interface DueShortcut {
	label: string;
	/** '' = « Sans date ». */
	date: string;
}

const FR_MONTH = new Intl.DateTimeFormat('fr-FR', {
	month: 'long',
	year: 'numeric',
	timeZone: 'UTC'
});
const FR_WEEKDAY = new Intl.DateTimeFormat('fr-FR', { weekday: 'short', timeZone: 'UTC' });

/** 1 = Monday … 7 = Sunday. */
function isoWeekday(date: string): number {
	const day = new Date(`${date}T00:00:00Z`).getUTCDay();
	return day === 0 ? 7 : day;
}

/** Next given weekday strictly after date (1 = Monday). */
function next(date: string, weekday: number): string {
	const diff = (weekday - isoWeekday(date) + 7) % 7 || 7;
	return addDays(date, diff);
}

export function shortcuts(today: string): DueShortcut[] {
	return [
		{ label: "Aujourd'hui", date: today },
		{ label: 'Demain', date: addDays(today, 1) },
		{ label: 'Ce week-end', date: next(today, 6) },
		{ label: 'Semaine prochaine', date: next(today, 1) },
		{ label: 'Sans date', date: '' }
	];
}

/** « lun. » next to a shortcut. */
export function weekdayShort(date: string): string {
	return FR_WEEKDAY.format(new Date(`${date}T00:00:00Z`));
}

/** Weeks of a month (month 1-12), Monday first; '' = a day of the neighbouring months. */
export function monthGrid(year: number, month: number): string[][] {
	const pad = (n: number) => String(n).padStart(2, '0');
	const first = `${year}-${pad(month)}-01`;
	const length = new Date(Date.UTC(year, month, 0)).getUTCDate();
	const days = [
		...Array<string>(isoWeekday(first) - 1).fill(''),
		...Array.from({ length }, (_, i) => `${year}-${pad(month)}-${pad(i + 1)}`)
	];
	const weeks: string[][] = [];
	for (let i = 0; i < days.length; i += 7) {
		const week = days.slice(i, i + 7);
		weeks.push([...week, ...Array<string>(7 - week.length).fill('')]);
	}
	return weeks;
}

export function monthTitle(year: number, month: number): string {
	const title = FR_MONTH.format(new Date(Date.UTC(year, month - 1, 1)));
	return title.charAt(0).toUpperCase() + title.slice(1);
}

/**
 * Time as typed in French: « 9 », « 9h », « 9h30 », « 09:30 », « 930 ».
 * Returns "HH:MM", '' for an empty input, null when not a time.
 */
export function parseTime(input: string): string | null {
	const s = input.trim().toLowerCase().replace(/\s+/g, '');
	if (!s) return '';
	const m = /^(\d{1,2})(?:[h:.]?(\d{2})?)h?$/.exec(s) ?? /^(\d{1,2})(\d{2})$/.exec(s);
	if (!m) return null;
	const h = Number(m[1]);
	const min = Number(m[2] ?? 0);
	if (h > 23 || min > 59) return null;
	return `${String(h).padStart(2, '0')}:${String(min).padStart(2, '0')}`;
}
