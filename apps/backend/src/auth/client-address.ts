import type { IncomingHttpHeaders } from 'node:http';
import { isIP } from 'node:net';

import ipaddr from 'ipaddr.js';

/** One spelling per address: an IPv4-mapped IPv6 address equals its IPv4 form. */
function canonical(address: string): string | undefined {
  // A zone index is never a client identity, and isIP accepts zones that ipaddr.js refuses.
  if (isIP(address) === 0 || address.includes('%')) return undefined;
  return ipaddr.process(address).toNormalizedString();
}

/**
 * The address the rate limits count (V3-18). Without a trusted proxy, or when the peer is not one
 * of them, it is the socket peer and `X-Forwarded-For` is ignored. For a trusted peer it is the
 * last `X-Forwarded-For` entry, the only one that proxy wrote itself; a missing or malformed last
 * entry falls back to the peer. `Forwarded` and `X-Real-IP` are never read.
 */
export function clientAddress(
  peer: string | undefined,
  forwardedFor: IncomingHttpHeaders['x-forwarded-for'],
  trusted: readonly string[],
): string | undefined {
  if (peer === undefined || forwardedFor === undefined || trusted.length === 0) return peer;
  const from = canonical(peer);
  if (from === undefined || !trusted.some((address) => canonical(address) === from)) return peer;
  const last = [forwardedFor].flat().join(',').split(',').at(-1)?.trim() ?? '';
  return canonical(last) ?? peer;
}
