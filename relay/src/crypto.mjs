// Password hashing (scrypt), opaque tokens, TOTP (RFC 6238) and helpers.
// Uses only node:crypto primitives.
import crypto from 'node:crypto';

export const SCRYPT = Object.freeze({ N: 16384, r: 8, p: 1, keylen: 32 });

export function scryptHash(password, saltHex, params = SCRYPT) {
  const salt = Buffer.from(saltHex, 'hex');
  return crypto.scryptSync(String(password), salt, params.keylen, { N: params.N, r: params.r, p: params.p }).toString('hex');
}

export function hashPassword(password) {
  const salt = crypto.randomBytes(16).toString('hex');
  return { salt, hash: scryptHash(password, salt) };
}

export function verifyPassword(password, saltHex, expectedHex) {
  try {
    const actual = Buffer.from(scryptHash(password, saltHex), 'hex');
    const expected = Buffer.from(String(expectedHex || ''), 'hex');
    return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
  } catch { return false; }
}

// Fixed dummy hash so unknown usernames cost the same as known ones.
const DUMMY_SALT = crypto.randomBytes(16).toString('hex');
const DUMMY_HASH = scryptHash('fluxshell-dummy-password', DUMMY_SALT);
export function dummyVerify(password) { verifyPassword(password, DUMMY_SALT, DUMMY_HASH); }

export function randomToken(bytes = 32) {
  return crypto.randomBytes(bytes).toString('base64url');
}

export function sha256Hex(value) {
  return crypto.createHash('sha256').update(value).digest('hex');
}

export function newId(bytes = 16) {
  return crypto.randomBytes(bytes).toString('hex');
}

// ---------- TOTP ----------
const B32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
export function base32Encode(buf) {
  let bits = 0, value = 0, out = '';
  for (const b of buf) {
    value = (value << 8) | b; bits += 8;
    while (bits >= 5) { out += B32[(value >>> (bits - 5)) & 31]; bits -= 5; }
  }
  if (bits > 0) out += B32[(value << (5 - bits)) & 31];
  return out;
}
export function base32Decode(str) {
  const clean = String(str).toUpperCase().replace(/=+$/, '').replace(/[^A-Z2-7]/g, '');
  let bits = 0, value = 0; const out = [];
  for (const c of clean) {
    value = (value << 5) | B32.indexOf(c); bits += 5;
    if (bits >= 8) { out.push((value >>> (bits - 8)) & 255); bits -= 8; }
  }
  return Buffer.from(out);
}

export function totpCode(secretBuf, counter) {
  const msg = Buffer.alloc(8);
  msg.writeBigUInt64BE(BigInt(counter));
  const mac = crypto.createHmac('sha1', secretBuf).update(msg).digest();
  const off = mac[mac.length - 1] & 0x0f;
  const bin = ((mac[off] & 0x7f) << 24) | (mac[off + 1] << 16) | (mac[off + 2] << 8) | mac[off + 3];
  return String(bin % 1_000_000).padStart(6, '0');
}

export function totpStep(nowMs = Date.now(), period = 30) {
  return Math.floor(nowMs / 1000 / period);
}

// Returns matching counter step or null. `afterStep` prevents code reuse.
export function verifyTotp(secretBase32, code, { nowMs = Date.now(), window = 1, afterStep = -1 } = {}) {
  if (!/^\d{6}$/.test(String(code || ''))) return null;
  const secret = base32Decode(secretBase32);
  if (secret.length < 10) return null;
  const step = totpStep(nowMs);
  for (let d = -window; d <= window; d++) {
    const s = step + d;
    if (s <= afterStep) continue;
    const expected = Buffer.from(totpCode(secret, s));
    const given = Buffer.from(String(code));
    if (expected.length === given.length && crypto.timingSafeEqual(expected, given)) return s;
  }
  return null;
}

export function newTotpSecret() {
  return base32Encode(crypto.randomBytes(20));
}

export function otpauthUri(issuer, account, secretBase32) {
  return `otpauth://totp/${encodeURIComponent(issuer)}:${encodeURIComponent(account)}?secret=${secretBase32}&issuer=${encodeURIComponent(issuer)}&algorithm=SHA1&digits=6&period=30`;
}
