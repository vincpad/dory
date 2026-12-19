// Next occurrence of a recurring task: same semantics as server/recurrence
// (Go) and the Android app, pinned by shared/fixtures/recurrence.json.
// Rules run on local calendar dates handled as UTC ("floating") dates, so DST
// never shifts a date; the due time is kept as is.
import { RRule, type Options } from 'rrule';

export interface CompletionInput {
	rrule: string;
	/** 'fixed' or 'after_completion' (anything else behaves as fixed). */
	mode: string;
	catchUp?: boolean;
	/** YYYY-MM-DD: the occurrence being completed. */
	dueDate: string;
	/** YYYY-MM-DD: local date of the completion. */
	completedOn: string;
	/** YYYY-MM-DD: local date now (defaults to completedOn). */
	today?: string;
}

export interface CompletionResult {
	/** Empty when the series ended. */
	nextDueDate: string;
	/** Rule to store: COUNT holds the remaining occurrences. */
	rrule: string;
	ended: boolean;
}

function toDate(s: string): Date {
	const [y, m, d] = s.split('-').map(Number);
	return new Date(Date.UTC(y, m - 1, d));
}

function fromDate(d: Date): string {
	return d.toISOString().slice(0, 10);
}

function options(rule: string): Partial<Options> {
	return RRule.parseString(rule.replace(/^RRULE:/i, ''));
}

/** Adds n months, clamped to the end of the target month (31/01 + 1 = 28/02). */
function addMonths(d: Date, n: number): Date {
	const first = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + n, 1));
	const last = new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0)).getUTCDate();
	return new Date(
		Date.UTC(first.getUTCFullYear(), first.getUTCMonth(), Math.min(d.getUTCDate(), last))
	);
}

function addPeriod(d: Date, freq: number | undefined, n: number): Date | null {
	switch (freq) {
		case RRule.DAILY:
			return new Date(d.getTime() + n * 86_400_000);
		case RRule.WEEKLY:
			return new Date(d.getTime() + 7 * n * 86_400_000);
		case RRule.MONTHLY:
			return addMonths(d, n);
		case RRule.YEARLY:
			return addMonths(d, 12 * n);
		default:
			return null;
	}
}

/**
 * - fixed: first occurrence after the completed one (the due date anchors the
 *   series); without catch_up, occurrences before today are skipped.
 * - after_completion: completion date + INTERVAL × FREQ, BY* parts ignored.
 * - COUNT = remaining occurrences (completed and skipped ones are consumed);
 *   UNTIL is inclusive.
 */
export function nextOccurrence(input: CompletionInput): CompletionResult {
	const due = toDate(input.dueDate);
	const done = toDate(input.completedOn);
	const today = toDate(input.today || input.completedOn);
	const opts = options(input.rrule);
	const count = opts.count ?? 0;
	const ended: CompletionResult = { nextDueDate: '', rrule: input.rrule, ended: true };

	let next: Date | null;
	let consumed = 1;
	if (input.mode === 'after_completion') {
		next = addPeriod(done, opts.freq, Math.max(opts.interval ?? 1, 1));
		if (next && opts.until && next > opts.until) return ended;
	} else {
		const rule = new RRule({ ...opts, dtstart: due });
		next = rule.after(due, false);
		while (next && !input.catchUp && next < today) {
			consumed++;
			next = rule.after(next, false);
		}
	}
	if (!next || (count > 0 && consumed >= count)) return ended;

	const stored =
		count > 0 ? input.rrule.replace(/(^|;)COUNT=\d+/, `$1COUNT=${count - consumed}`) : input.rrule;
	return { nextDueDate: fromDate(next), rrule: stored, ended: false };
}

/** First date on or after today matching the pattern, INTERVAL ignored. */
export function firstOccurrence(rule: string, today: string): string {
	const start = toDate(today);
	const next = new RRule({ ...options(rule), dtstart: start, interval: 1 }).after(start, true);
	return next ? fromDate(next) : '';
}
