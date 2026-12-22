import { describe, expect, it } from 'vitest';
import { monthGrid, monthTitle, parseTime, shortcuts, weekdayShort } from './duedate';

describe('date field', () => {
	it('offers the same shortcuts as the Android panel', () => {
		// Saturday 19 December 2026
		expect(shortcuts('2026-12-19').map((s) => s.date)).toEqual([
			'2026-12-19',
			'2026-12-20',
			'2026-12-26', // next Saturday, not today
			'2026-12-21', // next Monday
			''
		]);
		expect(weekdayShort('2026-12-21')).toBe('lun.');
	});

	it('lays months out Monday first, in French', () => {
		const december = monthGrid(2026, 12);
		expect(december[0].slice(0, 2)).toEqual(['', '2026-12-01']); // a Tuesday
		expect(december.every((w) => w.length === 7)).toBe(true);
		expect(december.flat().filter(Boolean)).toHaveLength(31);
		expect(monthGrid(2028, 2).flat().filter(Boolean)).toHaveLength(29);
		expect(monthTitle(2027, 1)).toBe('Janvier 2027');
	});

	it('reads times as typed in French, 24 h', () => {
		expect(parseTime('9')).toBe('09:00');
		expect(parseTime('9h')).toBe('09:00');
		expect(parseTime('9h30')).toBe('09:30');
		expect(parseTime('14:05')).toBe('14:05');
		expect(parseTime('930')).toBe('09:30');
		expect(parseTime(' 18 h 15 ')).toBe('18:15');
		expect(parseTime('')).toBe('');
		expect(parseTime('25h')).toBeNull();
		expect(parseTime('9h75')).toBeNull();
		expect(parseTime('demain')).toBeNull();
	});
});
