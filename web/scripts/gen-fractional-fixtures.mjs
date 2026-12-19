// Regenerates shared/fixtures/fractional_index.json from the reference
// implementation (npm `fractional-indexing`). The TS and Kotlin tests replay it.
// Usage (from web/): node scripts/gen-fractional-fixtures.mjs
import { writeFileSync } from 'node:fs';
import { generateKeyBetween, generateNKeysBetween } from 'fractional-indexing';

const attempt = (fn) => {
	try {
		return { expected: fn() };
	} catch {
		return { error: true };
	}
};

const pairs = [
	[null, null],
	['a0', null],
	[null, 'a0'],
	['a0', 'a1'],
	['a1', 'a2'],
	['a0', 'a0V'],
	['a0V', 'a1'],
	['a0', 'a00V'],
	['Zz', 'a0'],
	['Zz', null],
	['az', null],
	['b00', null],
	[null, 'A00000000000000000000000001'],
	['a1', 'a0'],
	['a0', 'a0'],
	['a10', null],
	['a0', 'a10'],
	['', null],
	['a', null],
	['zzzzzzzzzzzzzzzzzzzzzzzzzzz', null]
];

const between = pairs.map(([a, b]) => ({ a, b, ...attempt(() => generateKeyBetween(a, b)) }));

const nKeys = [
	[null, null, 5],
	['a0', 'a1', 5],
	['a0', null, 3],
	[null, 'a0', 3],
	['a0', 'a1', 0]
].map(([a, b, n]) => ({ a, b, n, ...attempt(() => generateNKeysBetween(a, b, n)) }));

// Appending 100 items one by one exercises integer-part growth (az -> b00).
const appended = [];
let last = null;
for (let i = 0; i < 100; i++) appended.push((last = generateKeyBetween(last, null)));
// Repeatedly inserting at the front.
const prepended = [];
let first = null;
for (let i = 0; i < 30; i++) prepended.push((first = generateKeyBetween(null, first)));
// Repeatedly inserting just after the first key (fraction growth).
const narrowing = [];
let hi = 'a1';
for (let i = 0; i < 30; i++) narrowing.push((hi = generateKeyBetween('a0', hi)));

const fixture = {
	description:
		'Fractional indexing (npm fractional-indexing 4.0.0, default alphabet). Keys compare by code unit. ' +
		'Entries with "error": true must be rejected. Regenerate with web/scripts/gen-fractional-fixtures.mjs.',
	between,
	nKeys,
	sequences: { appended, prepended, narrowing }
};
writeFileSync(
	'../shared/fixtures/fractional_index.json',
	JSON.stringify(fixture, null, '\t') + '\n'
);
console.log(`wrote ${between.length} between cases, ${nKeys.length} n-keys cases, 3 sequences`);
