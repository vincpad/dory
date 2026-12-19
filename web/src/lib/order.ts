// Manual ordering with fractional indexing: moving an item rewrites only its
// own `position`. Keys must be compared by code unit (plain < / >), never with
// localeCompare. The Android app implements the same algorithm and is checked
// against shared/fixtures/fractional_index.json.
import { generateKeyBetween, generateNKeysBetween } from 'fractional-indexing';

/** A key strictly between `before` and `after` (null = open end). */
export function keyBetween(before: string | null, after: string | null): string {
	return generateKeyBetween(before || null, after || null);
}

export function keysBetween(before: string | null, after: string | null, n: number): string[] {
	return generateNKeysBetween(before || null, after || null, n);
}

export function compareKeys(a: string, b: string): number {
	return a < b ? -1 : a > b ? 1 : 0;
}

/** Key for appending after the last of `siblings`. */
export function keyAfterLast(siblings: { position: string }[]): string {
	let last: string | null = null;
	for (const s of siblings) {
		if (s.position && (last === null || s.position > last)) last = s.position;
	}
	return keyBetween(last, null);
}

/**
 * New key for an item dropped at `index` in `siblings` (already sorted, and
 * not containing the moved item). index 0 = first, siblings.length = last.
 */
export function keyForIndex(siblings: { position: string }[], index: number): string {
	const before = index > 0 ? siblings[index - 1].position : null;
	const after = index < siblings.length ? siblings[index].position : null;
	if (before !== null && after !== null && before === after) {
		// Duplicate keys (concurrent inserts): fall back to just after `before`.
		return keyBetween(before, null);
	}
	return keyBetween(before, after);
}

/**
 * Key for `movedId` dropped before or after `targetId` within `ordered` (the
 * list as displayed, which may contain the moved item). Returns null when the
 * drop changes nothing.
 */
export function keyForDrop(
	ordered: { id: string; position: string }[],
	movedId: string,
	targetId: string,
	placement: 'before' | 'after'
): string | null {
	if (movedId === targetId) return null;
	const siblings = ordered.filter((item) => item.id !== movedId);
	const targetIndex = siblings.findIndex((item) => item.id === targetId);
	if (targetIndex < 0) return null;
	const index = placement === 'before' ? targetIndex : targetIndex + 1;
	const currentIndex = ordered.findIndex((item) => item.id === movedId);
	if (currentIndex === index) return null;
	return keyForIndex(siblings, index);
}
