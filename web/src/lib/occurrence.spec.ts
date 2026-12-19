import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { firstOccurrence, nextOccurrence } from './occurrence';

interface Fixture {
	cases: {
		id: string;
		rrule: string;
		mode: string;
		catch_up?: boolean;
		due_date: string;
		completed_on: string;
		today?: string;
		expected: { next_due_date: string | null; rrule: string };
	}[];
}

const fixture = JSON.parse(
	readFileSync(new URL('../../../shared/fixtures/recurrence.json', import.meta.url), 'utf8')
) as Fixture;

// Same table as server/recurrence (Go) and the Android app.
describe('shared recurrence fixtures', () => {
	it('has at least 25 cases', () => {
		expect(fixture.cases.length).toBeGreaterThanOrEqual(25);
	});

	for (const c of fixture.cases) {
		it(c.id, () => {
			const got = nextOccurrence({
				rrule: c.rrule,
				mode: c.mode,
				catchUp: c.catch_up,
				dueDate: c.due_date,
				completedOn: c.completed_on,
				today: c.today
			});
			if (c.expected.next_due_date === null) {
				expect(got.ended).toBe(true);
			} else {
				expect(got).toEqual({
					nextDueDate: c.expected.next_due_date,
					rrule: c.expected.rrule,
					ended: false
				});
			}
		});
	}
});

describe('firstOccurrence', () => {
	it('ignores the interval and includes today', () => {
		expect(firstOccurrence('FREQ=WEEKLY;INTERVAL=2;BYDAY=TU', '2026-12-19')).toBe('2026-12-22');
		expect(firstOccurrence('FREQ=WEEKLY;BYDAY=SA', '2026-12-19')).toBe('2026-12-19');
		expect(firstOccurrence('FREQ=MONTHLY;BYMONTHDAY=-1', '2026-12-19')).toBe('2026-12-31');
		expect(firstOccurrence('FREQ=DAILY;UNTIL=20261201', '2026-12-19')).toBe('');
	});
});
