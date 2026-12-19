import { readFileSync } from 'node:fs';
import { generateKeyBetween } from 'fractional-indexing';
import { describe, expect, it } from 'vitest';
import {
	compareKeys,
	keyAfterLast,
	keyBetween,
	keyForDrop,
	keyForIndex,
	keysBetween
} from './order';

interface Fixture {
	between: { a: string | null; b: string | null; expected?: string; error?: boolean }[];
	nKeys: { a: string | null; b: string | null; n: number; expected?: string[]; error?: boolean }[];
	sequences: { appended: string[]; prepended: string[]; narrowing: string[] };
}

const fixture = JSON.parse(
	readFileSync(new URL('../../../shared/fixtures/fractional_index.json', import.meta.url), 'utf8')
) as Fixture;

describe('shared fractional index fixtures', () => {
	for (const c of fixture.between) {
		it(`between(${c.a}, ${c.b})`, () => {
			// Error cases check the raw algorithm: the wrapper deliberately
			// maps "" (empty position) to null.
			if (c.error) {
				expect(() => generateKeyBetween(c.a, c.b)).toThrow();
				return;
			}
			expect(keyBetween(c.a, c.b)).toBe(c.expected);
		});
	}

	for (const c of fixture.nKeys) {
		it(`nKeys(${c.a}, ${c.b}, ${c.n})`, () => {
			expect(keysBetween(c.a, c.b, c.n)).toEqual(c.expected);
		});
	}

	it('appending, prepending and narrowing sequences', () => {
		let last: string | null = null;
		for (const expected of fixture.sequences.appended)
			expect((last = keyBetween(last, null))).toBe(expected);
		let first: string | null = null;
		for (const expected of fixture.sequences.prepended)
			expect((first = keyBetween(null, first))).toBe(expected);
		let hi = 'a1';
		for (const expected of fixture.sequences.narrowing)
			expect((hi = keyBetween('a0', hi))).toBe(expected);
	});

	it('sequences are strictly ordered by code unit', () => {
		const { appended, prepended, narrowing } = fixture.sequences;
		const increasing = (keys: string[]) =>
			keys.every((k, i) => i === 0 || compareKeys(keys[i - 1], k) < 0);
		expect(increasing(appended)).toBe(true);
		expect(increasing([...prepended].reverse())).toBe(true);
		expect(increasing([...narrowing].reverse())).toBe(true);
	});
});

describe('order helpers', () => {
	const items = (...keys: string[]) => keys.map((position) => ({ position }));

	it('keyAfterLast appends after the greatest key, ignoring empty ones', () => {
		expect(keyAfterLast([])).toBe('a0');
		expect(keyAfterLast(items('a1', '', 'a0'))).toBe('a2');
	});

	it('keyForIndex places an item between its new neighbours', () => {
		const siblings = items('a0', 'a1', 'a2');
		expect(keyForIndex(siblings, 0) < 'a0').toBe(true);
		const middle = keyForIndex(siblings, 1);
		expect(middle > 'a0' && middle < 'a1').toBe(true);
		expect(keyForIndex(siblings, 3) > 'a2').toBe(true);
	});

	it('keyForIndex survives duplicate keys from concurrent inserts', () => {
		const key = keyForIndex(items('a1', 'a1'), 1);
		expect(key > 'a1').toBe(true);
	});

	it('compareKeys uses code units, not locale order', () => {
		// "Z" (0x5A) sorts before "a" (0x61): localeCompare would say otherwise.
		expect(compareKeys('Zz', 'a0')).toBe(-1);
	});
});

describe('keyForDrop', () => {
	const list = [
		{ id: 'a', position: 'a0' },
		{ id: 'b', position: 'a1' },
		{ id: 'c', position: 'a2' }
	];

	it('moves the last item to the top', () => {
		const key = keyForDrop(list, 'c', 'a', 'before')!;
		expect(key < 'a0').toBe(true);
	});

	it('moves the first item between the other two', () => {
		const key = keyForDrop(list, 'a', 'b', 'after')!;
		expect(key > 'a1' && key < 'a2').toBe(true);
	});

	it('returns null when the item does not move', () => {
		expect(keyForDrop(list, 'b', 'b', 'before')).toBeNull();
		expect(keyForDrop(list, 'b', 'a', 'after')).toBeNull();
		expect(keyForDrop(list, 'b', 'c', 'before')).toBeNull();
	});
});
