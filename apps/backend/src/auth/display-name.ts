// D-226: the name shown for an account. It is never unique, never identifies an account and is
// never used to find, match or link one.

/** Unicode code points. The contract's `DisplayName` has the same limit. */
export const MAX_DISPLAY_NAME = 100;

/** Runs of whitespace become one space and the ends are trimmed; the contract checks the rest. */
export function normalizeDisplayName(value: string): string {
  return value.replace(/[\s\p{Z}]+/gu, ' ').trim();
}

/**
 * The `name` claim of a verified Google ID token as a display name. A long one is cut to the limit;
 * a missing, blank or unusable one is null and never fails the sign-in.
 */
export function googleDisplayName(claim: unknown): string | null {
  if (typeof claim !== 'string') return null;
  const name = normalizeDisplayName(claim);
  if (!name.isWellFormed() || /\p{Cc}/u.test(name)) return null;
  return [...name].slice(0, MAX_DISPLAY_NAME).join('').trimEnd() || null;
}
