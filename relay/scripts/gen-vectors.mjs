#!/usr/bin/env node
// Generates cross-platform E2EE protocol v2 test vectors.
// TEST ONLY: all key pairs are derived from public fixed seeds and are never used by the product.
// Usage: node scripts/gen-vectors.mjs [outputFile]
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const outFile = process.argv[2] || path.join(process.cwd(), 'testdata', 'v2-vectors.json');

const b64 = (buf) => Buffer.from(buf).toString('base64');
const sha256 = (data) => crypto.createHash('sha256').update(data).digest();
const SPKI_P256_PREFIX = Buffer.from('3059301306072a8648ce3d020106082a8648ce3d030107034200', 'hex');

function seedKey(label) {
  // Fixed public seed -> private scalar (mod n-1, +1) and public point via ECDH.
  const scalar = sha256(Buffer.from('fluxshell-test-vector-' + label, 'utf8'));
  const ecdh = crypto.createECDH('prime256v1');
  ecdh.setPrivateKey(scalar);
  const pubUncompressed = ecdh.getPublicKey(); // 0x04 || X || Y
  const spki = Buffer.concat([SPKI_P256_PREFIX, pubUncompressed]);
  // Build PKCS8 for the private key through JWK.
  const x = pubUncompressed.subarray(1, 33).toString('base64url');
  const y = pubUncompressed.subarray(33, 65).toString('base64url');
  const d = scalar.toString('base64url');
  const keyObj = crypto.createPrivateKey({ key: { kty: 'EC', crv: 'P-256', x, y, d }, format: 'jwk' });
  return { scalar, pubUncompressed, spki, pkcs8: keyObj.export({ type: 'pkcs8', format: 'der' }), keyObj };
}

function signP1363(keyObj, data) {
  return crypto.sign('sha256', Buffer.from(data, 'utf8'), { key: keyObj, dsaEncoding: 'ieee-p1363' });
}
function device(deviceId, label) {
  const sign = seedKey(label + '-sign'); const kex = seedKey(label + '-kex');
  const signPub = b64(sign.spki), kexPub = b64(kex.spki);
  const fingerprint = sha256(Buffer.from(`fluxshell-device-v2\n${deviceId}\n${signPub}\n${kexPub}`, 'utf8')).subarray(0, 16).toString('hex');
  return {
    deviceId, signPrivatePkcs8: b64(sign.pkcs8), signPublicSpki: signPub, kexPrivatePkcs8: b64(kex.pkcs8), kexPublicSpki: kexPub, fingerprint,
    _sign: sign, _kex: kex,
  };
}
function publicPart(d) { const { _sign, _kex, ...rest } = d; return rest; }

function hkdf(ikm, salt, info, len = 32) {
  const prk = crypto.createHmac('sha256', salt).update(ikm).digest();
  const out = []; let prev = Buffer.alloc(0); let counter = 1;
  while (Buffer.concat(out).length < len) { prev = crypto.createHmac('sha256', prk).update(Buffer.concat([prev, Buffer.from(info, 'utf8'), Buffer.from([counter++])])).digest(); out.push(prev); }
  return Buffer.concat(out).subarray(0, len);
}

function seal(env, sender, recipient, opts) {
  const { purpose, id, ts, seq, plaintext, eph } = opts;
  const ephPubB64 = b64(eph.spki);
  const shared = eph.ecdh.computeSecret(recipient._kex.pubUncompressed);
  const salt = sha256(Buffer.from(`${sender.deviceId}|${recipient.deviceId}|${ephPubB64}`, 'utf8'));
  const info = `fluxshell/v2/${purpose}/aes-256-gcm`;
  const key = hkdf(shared, salt, info, 32);
  const nonce = Buffer.from(opts.nonce);
  const aad = Buffer.from(`fluxshell-envelope-v2|${purpose}|${id}|${sender.deviceId}|${recipient.deviceId}|${ts}|${seq}|${ephPubB64}`, 'utf8');
  const cipher = crypto.createCipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 });
  cipher.setAAD(aad);
  const ct = Buffer.concat([cipher.update(plaintext), cipher.final(), cipher.getAuthTag()]);
  const canonical = `fluxshell-envelope-v2\n${purpose}\n${id}\n${sender.deviceId}\n${recipient.deviceId}\n${ts}\n${seq}\n${ephPubB64}\n${b64(nonce)}\n${b64(ct)}`;
  const sig = signP1363(sender._sign.keyObj, canonical);
  return {
    canonical, key,
    envelope: { v: 2, purpose, id, from: sender.deviceId, to: recipient.deviceId, ts, seq, eph: ephPubB64, n: b64(nonce), ct: b64(ct), sig: b64(sig) },
  };
}

function makeEcdh(label) {
  const k = seedKey(label);
  const ecdh = crypto.createECDH('prime256v1'); ecdh.setPrivateKey(k.scalar);
  return { ecdh, spki: k.spki, pkcs8: k.pkcs8 };
}

function sas(code, a, b) {
  const bundle = (d) => `${d.deviceId}|${d.signPublicSpki}|${d.kexPublicSpki}`;
  const items = [bundle(a), bundle(b)].sort();
  const digest = sha256(Buffer.from(`fluxshell-sas-v2\n${code}\n${items.join('\n')}`, 'utf8'));
  const n = digest.readUInt32BE(0) % 1000000;
  return String(n).padStart(6, '0');
}

const A = device('a1b2c3d4e5f60718293a4b5c6d7e8f90', 'device-a');
const B = device('0f1e2d3c4b5a69788796a5b4c3d2e1f0', 'device-b');

const ephAB = makeEcdh('eph-a-to-b');
const nonceAB = Buffer.from('000102030405060708090a0b', 'hex');
const tsAB = 1766100000000;
const plaintextAB = Buffer.from(JSON.stringify({ kind: 'sync-offer', requestId: '00112233445566778899aabbccddeeff', doc: { note: 'fluxshell-vector' } }), 'utf8');
const sealedAB = seal(null, A, B, { purpose: 'sync', id: '11112222333344445555666677778888', ts: tsAB, seq: 7, plaintext: plaintextAB, eph: ephAB, nonce: nonceAB });

const ephBA = makeEcdh('eph-b-to-a');
const nonceBA = Buffer.from('0a0b0c0d0e0f101112131415', 'hex');
const tsBA = 1766100001000;
const plaintextBA = Buffer.from('fluxshell-vector-reply', 'utf8');
const sealedBA = seal(null, B, A, { purpose: 'remote', id: 'aaaabbbbccccddddeeeeffff00001111', ts: tsBA, seq: 3, plaintext: plaintextBA, eph: ephBA, nonce: nonceBA });

const code = '482913';
const vectors = {
  description: 'FluxShell protocol v2 TEST VECTORS ONLY. Keys are derived from public fixed seeds (fluxshell-test-vector-*) and must never be used in production.',
  protocol: 2,
  devices: { a: publicPart(A), b: publicPart(B), privateKeys: { a: { signPrivatePkcs8: A.signPrivatePkcs8, kexPrivatePkcs8: A.kexPrivatePkcs8 }, b: { signPrivatePkcs8: B.signPrivatePkcs8, kexPrivatePkcs8: B.kexPrivatePkcs8 } } },
  envelopeAB: {
    purpose: 'sync', id: '11112222333344445555666677778888', ts: tsAB, seq: 7,
    ephPrivatePkcs8: b64(ephAB.pkcs8), ephPublicSpki: b64(ephAB.spki), nonce: b64(nonceAB), plaintext: b64(plaintextAB),
    derivedKey: b64(sealedAB.key), aad: `fluxshell-envelope-v2|sync|11112222333344445555666677778888|${A.deviceId}|${B.deviceId}|${tsAB}|7|${b64(ephAB.spki)}`,
    canonical: sealedAB.canonical, envelope: sealedAB.envelope,
  },
  envelopeBA: {
    purpose: 'remote', id: 'aaaabbbbccccddddeeeeffff00001111', ts: tsBA, seq: 3,
    ephPrivatePkcs8: b64(ephBA.pkcs8), ephPublicSpki: b64(ephBA.spki), nonce: b64(nonceBA), plaintext: b64(plaintextBA),
    derivedKey: b64(sealedBA.key), aad: `fluxshell-envelope-v2|remote|aaaabbbbccccddddeeeeffff00001111|${B.deviceId}|${A.deviceId}|${tsBA}|3|${b64(ephBA.spki)}`,
    canonical: sealedBA.canonical, envelope: sealedBA.envelope,
  },
  sas: { code, a: A.deviceId, b: B.deviceId, expected: sas(code, A, B) },
};
fs.mkdirSync(path.dirname(outFile), { recursive: true });
fs.writeFileSync(outFile, JSON.stringify(vectors, null, 2));
console.log('Wrote test vectors:', outFile, 'SAS:', vectors.sas.expected, 'A fingerprint:', A.fingerprint, 'B fingerprint:', B.fingerprint);
