import { catalog } from '../generated/planner-catalog.js';

const { alphabet } = catalog;

// A terminal minimum digit would make some adjacent bounds inseparable (A and A0).
export function validKey(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && !value.endsWith('0') &&
    [...value].every((digit) => alphabet.includes(digit));
}

/** Strict midpoint of distinct neighbors. Null denotes an unbounded side. */
export function between(left: string | null, right: string | null): string {
  if ((left !== null && !validKey(left)) || (right !== null && !validKey(right)) ||
      (left !== null && right !== null && left >= right)) throw new RangeError('Invalid sort interval');
  let prefix = '';
  for (let i = 0; ; i++) {
    const low = alphabet.indexOf(left?.[i] ?? '0');
    const upper = right?.[i];
    const high = upper === undefined ? alphabet.length : alphabet.indexOf(upper);
    if (high - low > 1) return prefix + alphabet[Math.floor((low + high) / 2)];
    prefix += alphabet[low];
    if (high > low) right = null; // Any suffix now lies below the original upper bound.
  }
}

type Ordered = { sort_key: string; id: string };

export function compareOrder(a: Ordered, b: Ordered): number {
  if (a.sort_key !== b.sort_key) return a.sort_key < b.sort_key ? -1 : 1;
  return a.id === b.id ? 0 : a.id < b.id ? -1 : 1;
}
