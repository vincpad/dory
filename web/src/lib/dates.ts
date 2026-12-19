// Calendar helpers. Due dates are local calendar dates (YYYY-MM-DD) in the
// task's IANA timezone: never convert them to UTC instants.

export const DEFAULT_TIMEZONE = 'Europe/Paris';

/** Today's calendar date in `timeZone` at instant `now`. */
export function todayIn(now: Date, timeZone = DEFAULT_TIMEZONE): string {
	// en-CA formats as YYYY-MM-DD.
	return new Intl.DateTimeFormat('en-CA', {
		timeZone,
		year: 'numeric',
		month: '2-digit',
		day: '2-digit'
	}).format(now);
}

/** Adds `n` calendar days to a YYYY-MM-DD date. */
export function addDays(date: string, n: number): string {
	const [y, m, d] = date.split('-').map(Number);
	const t = new Date(Date.UTC(y, m - 1, d + n));
	return t.toISOString().slice(0, 10);
}

export function isOverdue(dueDate: string, today: string): boolean {
	return dueDate !== '' && dueDate < today;
}

const dayFormat = new Intl.DateTimeFormat('fr-FR', {
	weekday: 'short',
	day: 'numeric',
	month: 'short',
	timeZone: 'UTC'
});
const dayFormatLong = new Intl.DateTimeFormat('fr-FR', {
	weekday: 'long',
	day: 'numeric',
	month: 'long',
	timeZone: 'UTC'
});

function asUTC(date: string): Date {
	const [y, m, d] = date.split('-').map(Number);
	return new Date(Date.UTC(y, m - 1, d));
}

/** Short French label: « Aujourd'hui », « Demain », « Hier » or « lun. 21 déc. ». */
export function formatDue(date: string, today: string): string {
	if (date === today) return "Aujourd'hui";
	if (date === addDays(today, 1)) return 'Demain';
	if (date === addDays(today, -1)) return 'Hier';
	return dayFormat.format(asUTC(date));
}

/** « Samedi 19 décembre ». */
export function formatLongDate(date: string): string {
	const long = dayFormatLong.format(asUTC(date));
	return long.charAt(0).toUpperCase() + long.slice(1);
}

/** Day heading for grouped lists: « Demain · Dimanche 20 décembre ». */
export function formatDayHeading(date: string, today: string): string {
	const long = formatLongDate(date);
	if (date === today) return `Aujourd'hui · ${long}`;
	if (date === addDays(today, 1)) return `Demain · ${long}`;
	return long;
}
