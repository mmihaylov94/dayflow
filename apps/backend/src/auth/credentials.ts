import { argon2, randomBytes, timingSafeEqual } from 'node:crypto';
import { promisify } from 'node:util';

const derive = promisify(argon2);
const parameters = { memory: 19 * 1024, passes: 2, parallelism: 1, tagLength: 32 };
const prefix = '$argon2id$v=19$m=19456,t=2,p=1$';

function encode(bytes: Buffer): string {
  return bytes.toString('base64').replace(/=+$/, '');
}

export async function hashPassword(password: string): Promise<string> {
  const nonce = randomBytes(16);
  const bytes = await derive('argon2id', { ...parameters, message: password, nonce });
  return prefix + encode(nonce) + '$' + encode(bytes);
}

/** Match a known parameter set only. Missing credentials still cost one full derivation. */
export async function matchesPassword(password: string, hash: string | undefined): Promise<boolean> {
  const [salt, digest] = hash?.startsWith(prefix) ? hash.slice(prefix.length).split('$') : [];
  const nonce = salt ? Buffer.from(salt, 'base64') : randomBytes(16);
  const expected = digest ? Buffer.from(digest, 'base64') : Buffer.alloc(parameters.tagLength);
  const bytes = await derive('argon2id', { ...parameters, message: password, nonce });
  return timingSafeEqual(bytes, expected) && !!digest;
}
