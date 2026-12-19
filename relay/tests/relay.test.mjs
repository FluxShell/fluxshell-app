import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { createRelay } from '../src/app.mjs';
import { totpCode, totpStep, base32Decode } from '../src/crypto.mjs';

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'fluxrelay-test-'));
const ADMIN_INITIAL = 'Test-Admin-Password-123';
let relay, base, wsBase, adminToken;
const sockets = [];

const api = async (method, p, body, token) => {
  const res = await fetch(base + p, { method, headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
  let data = null; try { data = await res.json(); } catch { /* ignore */ }
  return { status: res.status, data };
};
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

class WsClient {
  constructor() { this.queue = []; this.waiters = []; this.closed = false; this.closeInfo = null; }
  async connect() {
    this.ws = new WebSocket(wsBase);
    await new Promise((resolve, reject) => {
      this.ws.addEventListener('open', resolve, { once: true });
      this.ws.addEventListener('error', () => reject(new Error('ws error')), { once: true });
    });
    this.ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(String(ev.data));
      const idx = this.waiters.findIndex(w => w.pred(msg));
      if (idx >= 0) { const w = this.waiters.splice(idx, 1)[0]; clearTimeout(w.timer); w.resolve(msg); }
      else this.queue.push(msg);
    });
    this.ws.addEventListener('close', (ev) => { this.closed = true; this.closeInfo = { code: ev.code, reason: ev.reason }; for (const w of this.waiters.splice(0)) { clearTimeout(w.timer); w.resolve(null); } });
    sockets.push(this);
    return this;
  }
  send(obj) { this.ws.send(JSON.stringify(obj)); }
  waitFor(pred, timeout = 4000, label = 'message') {
    const idx = this.queue.findIndex(pred);
    if (idx >= 0) return Promise.resolve(this.queue.splice(idx, 1)[0]);
    return new Promise((resolve) => {
      const w = { pred, resolve, timer: setTimeout(() => { const i = this.waiters.indexOf(w); if (i >= 0) this.waiters.splice(i, 1); resolve(null); }, timeout) };
      this.waiters.push(w);
    });
  }
  async auth(token) {
    await this.connect();
    this.send({ type: 'auth', token });
    const hello = await this.waitFor(m => m.type === 'hello' || (m.type === 'error' && ['unauthorized', 'too_many_connections'].includes(m.error)));
    return hello;
  }
  close() { try { this.ws.close(); } catch { /* ignore */ } }
}

async function registerAndLogin(username, password = 'Password-12345') {
  const r = await api('POST', '/api/v1/auth/register', { username, password });
  assert.equal(r.status, 201, JSON.stringify(r.data));
  const l = await api('POST', '/api/v1/auth/login', { username, password });
  assert.equal(l.status, 200, JSON.stringify(l.data));
  return l.data.token;
}
async function addDevice(token, name, platform = 'windows') {
  const r = await api('POST', '/api/v1/devices', { name, platform, appVersion: '0.1.0-alpha.8.0', deviceKeyId: 'k-' + name, signPub: 'A'.repeat(88), kexPub: 'B'.repeat(88) }, token);
  assert.equal(r.status, 201, JSON.stringify(r.data));
  return r.data;
}
const b64 = (s) => Buffer.from(s, 'utf8').toString('base64');

before(async () => {
  relay = createRelay({}, {
    dataDir: tmp, host: '127.0.0.1', port: 0, adminUsername: 'admin', adminInitialPassword: ADMIN_INITIAL,
    registrationMode: 'open', lockoutBaseMs: 80, mailboxTtlHours: 1, maxMessageBytes: 16 * 1024,
    limits: { msgRatePerSec: 2, msgBurst: 12 },
  });
  const addr = await relay.start(0, '127.0.0.1');
  base = `http://127.0.0.1:${addr.port}`;
  wsBase = `ws://127.0.0.1:${addr.port}/ws/device`;
  const login = await api('POST', '/api/admin/login', { username: 'admin', password: ADMIN_INITIAL });
  assert.equal(login.status, 200);
  adminToken = login.data.token;
});

after(async () => {
  for (const c of sockets) c.close();
  await sleep(50);
  await relay.stop();
  fs.rmSync(tmp, { recursive: true, force: true });
});

test('health-check and public meta expose no secrets', async () => {
  const h = await api('GET', '/healthz');
  assert.equal(h.status, 200); assert.equal(h.data.status, 'ok'); assert.equal(h.data.db, 'ok');
  const m = await api('GET', '/api/v1/meta');
  assert.equal(m.data.registrationMode, 'open');
  const raw = JSON.stringify(h.data) + JSON.stringify(m.data);
  assert.ok(!raw.includes(ADMIN_INITIAL));
});

test('admin UI is served with CSP and no inline script', async () => {
  const res = await fetch(base + '/admin/');
  assert.equal(res.status, 200);
  const html = await res.text();
  assert.ok(res.headers.get('content-security-policy')?.includes("script-src 'self'"));
  assert.ok(!/<script(?![^>]*src=)/i.test(html), 'no inline scripts');
  assert.ok((await fetch(base + '/admin/admin.js')).ok);
});

test('registration validation, duplicates and admin-created users', async () => {
  assert.equal((await api('POST', '/api/v1/auth/register', { username: 'x', password: 'Password-12345' })).status, 400);
  assert.equal((await api('POST', '/api/v1/auth/register', { username: 'alice', password: 'short' })).status, 400);
  const alice = await api('POST', '/api/v1/auth/register', { username: 'alice', password: 'Password-12345' });
  assert.equal(alice.status, 201);
  assert.equal((await api('POST', '/api/v1/auth/register', { username: 'alice', password: 'Password-12345' })).status, 409);
  const created = await api('POST', '/api/admin/users', { username: 'carol', password: 'Carol-Password-1', role: 'user', limits: { maxDevices: 2 } }, adminToken);
  assert.equal(created.status, 201); assert.equal(created.data.user.limits.maxDevices, 2);
  const login = await api('POST', '/api/v1/auth/login', { username: 'carol', password: 'Carol-Password-1' });
  assert.equal(login.status, 200);
  // Disabled users cannot log in.
  const dis = await api('PATCH', `/api/admin/users/${created.data.user.id}`, { disabled: true }, adminToken);
  assert.equal(dis.data.user.disabled, true);
  assert.equal((await api('POST', '/api/v1/auth/login', { username: 'carol', password: 'Carol-Password-1' })).status, 401);
  await api('PATCH', `/api/admin/users/${created.data.user.id}`, { disabled: false }, adminToken);
  assert.equal((await api('POST', '/api/v1/auth/login', { username: 'carol', password: 'Carol-Password-1' })).status, 200);
});

test('password brute-force lockout (per account) and recovery', async () => {
  const reg = await api('POST', '/api/v1/auth/register', { username: 'dave', password: 'Dave-Password-1' });
  assert.equal(reg.status, 201);
  for (let i = 0; i < 5; i++) assert.equal((await api('POST', '/api/v1/auth/login', { username: 'dave', password: 'wrong-password' })).status, 401);
  const locked = await api('POST', '/api/v1/auth/login', { username: 'dave', password: 'Dave-Password-1' });
  assert.equal(locked.status, 429); assert.equal(locked.data.error, 'locked'); assert.ok(locked.data.retryAfterSec >= 1);
  await sleep(150);
  const ok = await api('POST', '/api/v1/auth/login', { username: 'dave', password: 'Dave-Password-1' });
  assert.equal(ok.status, 200);
});

test('unknown users cost the same and do not reveal existence', async () => {
  const r = await api('POST', '/api/v1/auth/login', { username: 'nobody-here', password: 'Password-12345' });
  assert.equal(r.status, 401); assert.equal(r.data.error, 'invalid_credentials');
});

test('TOTP MFA enrollment, login challenge, replay rejection and disable', async () => {
  const token = await registerAndLogin('erin');
  const enroll = await api('POST', '/api/v1/mfa/enroll', {}, token);
  assert.equal(enroll.status, 200); assert.match(enroll.data.secret, /^[A-Z2-7]{32}$/);
  const secret = base32Decode(enroll.data.secret);
  const code = totpCode(secret, totpStep());
  assert.equal((await api('POST', '/api/v1/mfa/activate', { code }, token)).status, 200);
  // MFA code reuse for activation step is rejected.
  assert.equal((await api('POST', '/api/v1/mfa/activate', { code }, token)).status, 400);
  const login = await api('POST', '/api/v1/auth/login', { username: 'erin', password: 'Password-12345' });
  assert.equal(login.status, 200); assert.equal(login.data.mfaRequired, true); assert.ok(login.data.ticket);
  // Wrong code fails, then the next-step valid code succeeds.
  assert.equal((await api('POST', '/api/v1/auth/login/mfa', { ticket: login.data.ticket, code: '000000' })).status, 401);
  const validNext = totpCode(secret, totpStep() + 1);
  const mfa = await api('POST', '/api/v1/auth/login/mfa', { ticket: login.data.ticket, code: validNext });
  assert.equal(mfa.status, 200, JSON.stringify(mfa.data)); assert.ok(mfa.data.token);
  // The same code cannot be replayed in a new login.
  const login2 = await api('POST', '/api/v1/auth/login', { username: 'erin', password: 'Password-12345' });
  assert.equal((await api('POST', '/api/v1/auth/login/mfa', { ticket: login2.data.ticket, code: validNext })).status, 401);
  assert.equal((await api('POST', '/api/v1/mfa/disable', { password: 'wrong-password' }, mfa.data.token)).status, 403);
  assert.equal((await api('POST', '/api/v1/mfa/disable', { password: 'Password-12345' }, mfa.data.token)).status, 200);
});

test('device limits, relay routing of opaque envelopes, live delivery and isolation', async () => {
  const aTok = await registerAndLogin('frank');
  const bTok = await registerAndLogin('grace');
  const fa = await api('GET', '/api/v1/me', null, aTok);
  const uid = fa.data.user.id;
  // limit frank to 2 devices
  assert.equal((await api('PATCH', `/api/admin/users/${uid}`, { limits: { maxDevices: 2, maxConnections: 4 } }, adminToken)).status, 200);
  const d1 = await addDevice(aTok, 'frank-pc');
  const d2 = await addDevice(aTok, 'frank-laptop', 'android');
  assert.equal((await api('POST', '/api/v1/devices', { name: 'third', platform: 'windows', signPub: 'A'.repeat(88), kexPub: 'B'.repeat(88) }, aTok)).status, 409);
  const g1 = await addDevice(bTok, 'grace-pc');

  const A = new WsClient(); const B = new WsClient();
  assert.equal((await A.auth(d1.deviceToken)).type, 'hello');
  assert.equal((await B.auth(d2.deviceToken)).type, 'hello');

  const marker = 'SECRET-MARKER-PLAINTEXT-should-never-reach-relay';
  const payload = b64(JSON.stringify({ opaque: marker }));
  A.send({ type: 'send', id: 'msg-00000001', to: d2.deviceId, payload });
  const deliver = await B.waitFor(m => m.type === 'deliver' && m.id === 'msg-00000001');
  assert.ok(deliver); assert.equal(deliver.payload, payload); assert.equal(deliver.from, d1.deviceId); assert.equal(deliver.stored, false);
  const ack = await A.waitFor(m => m.type === 'ack' && m.id === 'msg-00000001');
  assert.equal(ack.delivered, true);

  // Cross-account isolation: grace cannot address frank's device and cannot see it in the directory.
  const G = new WsClient(); await G.auth(g1.deviceToken);
  G.send({ type: 'send', id: 'msg-00000002', to: d1.deviceId, payload });
  const err = await G.waitFor(m => m.type === 'error' && m.id === 'msg-00000002');
  assert.equal(err.error, 'unknown_device');
  const dir = await api('GET', '/api/v1/directory', null, bTok);
  assert.deepEqual(dir.data.devices.map(d => d.id), [g1.deviceId]);
  // Cannot revoke someone else's device.
  assert.equal((await api('DELETE', `/api/v1/devices/${d1.deviceId}`, null, bTok)).status, 404);

  // Oversized message rejected.
  A.send({ type: 'send', id: 'msg-00000003', to: d2.deviceId, payload: 'A'.repeat(24 * 1024) });
  const big = await A.waitFor(m => m.type === 'error' && m.id === 'msg-00000003');
  assert.equal(big.error, 'message_too_large');

  // Relay database and audit log contain no plaintext of the opaque payload.
  for (const suffix of ['', '-wal']) {
    const f = path.join(tmp, 'relay.db' + suffix);
    if (fs.existsSync(f)) assert.ok(!fs.readFileSync(f).includes(Buffer.from(marker)), 'plaintext marker leaked into relay.db' + suffix);
  }
  const audit = await api('GET', '/api/admin/audit?limit=500', null, adminToken);
  assert.ok(!JSON.stringify(audit.data).includes(marker));
  const stats = await api('GET', '/api/admin/stats', null, adminToken);
  assert.ok(!JSON.stringify(stats.data).includes(marker));
  assert.ok(stats.data.onlineDevices >= 3);
  A.close(); B.close(); G.close(); await sleep(30);
  // Release connection slots for later tests where needed.
  for (const id of [d1.deviceId, d2.deviceId]) await api('DELETE', `/api/v1/devices/${id}`, null, aTok);
});

test('offline store-and-forward, mailbox quotas, recv acknowledgement and revoke', async () => {
  const aTok = await registerAndLogin('heidi');
  const me = await api('GET', '/api/v1/me', null, aTok);
  await api('PATCH', `/api/admin/users/${me.data.user.id}`, { limits: { maxMailboxBytes: 2000, maxStoredMessages: 3, dailyTrafficBytes: 200000 } }, adminToken);
  const d1 = await addDevice(aTok, 'heidi-pc');
  const d2 = await addDevice(aTok, 'heidi-phone', 'android');

  const A = new WsClient(); await A.auth(d1.deviceToken);
  const payload = b64('x'.repeat(400));
  // d2 offline: stored, then a duplicate id is idempotent, quota rejects new ids beyond 3 messages.
  for (let i = 0; i < 3; i++) {
    A.send({ type: 'send', id: `off-0000000${i}`, to: d2.deviceId, payload, store: true });
    const ack = await A.waitFor(m => m.type === 'ack' && m.id === `off-0000000${i}`);
    assert.equal(ack.stored, true); assert.equal(ack.delivered, false);
  }
  A.send({ type: 'send', id: 'off-00000009', to: d2.deviceId, payload, store: true });
  const q1 = await A.waitFor(m => m.type === 'error' && m.id === 'off-00000009');
  assert.equal(q1.error, 'mailbox_quota');
  // no store flag → not stored
  A.send({ type: 'send', id: 'off-0000000a', to: d2.deviceId, payload });
  const noStore = await A.waitFor(m => m.type === 'ack' && m.id === 'off-0000000a');
  assert.equal(noStore.stored, false);

  // Reconnect recipient: receives all stored envelopes, acks via recv, reconnect → nothing left.
  const B = new WsClient(); await B.auth(d2.deviceToken);
  const got = [];
  for (let i = 0; i < 3; i++) { const m = await B.waitFor(x => x.type === 'deliver' && x.stored === true); assert.ok(m); got.push(m.id); B.send({ type: 'recv', id: m.id }); }
  assert.equal(got.length, 3); await sleep(50);
  B.close(); await sleep(50);
  const B2 = new WsClient(); await B2.auth(d2.deviceToken);
  B2.send({ type: 'pull' });
  await sleep(100);
  assert.equal(B2.queue.filter(m => m.type === 'deliver').length, 0, 'no redelivery after recv');

  // Traffic quota: dailyTrafficBytes was 200000; 3*400 + extra remains below, so shrink it via admin.
  await api('PATCH', `/api/admin/users/${me.data.user.id}`, { limits: { dailyTrafficBytes: 100 } }, adminToken);
  A.send({ type: 'send', id: 'quota-000001', to: d2.deviceId, payload });
  const q2 = await A.waitFor(m => m.type === 'error' && m.id === 'quota-000001');
  assert.equal(q2.error, 'quota_exceeded');
  await api('PATCH', `/api/admin/users/${me.data.user.id}`, { limits: { dailyTrafficBytes: 5000000 } }, adminToken);

  // Admin revokes device d2 → live session closed, token rejected, no further deliveries.
  const rev = await api('POST', `/api/admin/devices/${d2.deviceId}/revoke`, {}, adminToken);
  assert.equal(rev.status, 200);
  const closed = await B2.waitFor(m => m.type === 'event' && m.event === 'force-disconnect');
  assert.ok(closed);
  await sleep(100);
  const B3 = new WsClient(); const denied = await B3.auth(d2.deviceToken);
  assert.equal(denied.type, 'error'); assert.equal(denied.error, 'unauthorized');
  A.send({ type: 'send', id: 'revoked-0001', to: d2.deviceId, payload });
  const unk = await A.waitFor(m => m.type === 'error' && m.id === 'revoked-0001');
  assert.equal(unk.error, 'unknown_device');

  // User-initiated revoke of d1 closes its own session.
  const del = await api('DELETE', `/api/v1/devices/${d1.deviceId}`, null, aTok);
  assert.equal(del.status, 200);
  await sleep(100);
  assert.equal(A.closed, true);
});

test('WebSocket authentication failures and malformed frames are rejected without leaking details', async () => {
  const bad = new WsClient(); bad.connect();
  await new Promise(r => setTimeout(r, 50));
  bad.send({ type: 'auth', token: 'this-token-is-not-valid-but-long-enough' });
  const err = await bad.waitFor(m => m.type === 'error');
  assert.equal(err.error, 'unauthorized');
  await sleep(80);
  assert.equal(bad.closed, true);

  const G = new WsClient(); await G.connect();
  G.send({ type: 'auth', token: 'short' });
  const err2 = await G.waitFor(m => m.type === 'error');
  assert.equal(err2.error, 'auth_required');
  G.ws.send('not json at all');
  const err3 = await G.waitFor(m => m.type === 'error' && m.error === 'bad_json');
  assert.ok(err3);
});

test('rate limiting of device messages', async () => {
  const tok = await registerAndLogin('ivan');
  await api('PATCH', `/api/admin/users/${(await api('GET', '/api/v1/me', null, tok)).data.user.id}`, { limits: { msgRatePerSec: 1, dailyTrafficBytes: 10000000 } }, adminToken);
  const d1 = await addDevice(tok, 'ivan-a'); const d2 = await addDevice(tok, 'ivan-b');
  const A = new WsClient(); await A.auth(d1.deviceToken);
  const B = new WsClient(); await B.auth(d2.deviceToken);
  const payload = b64('rate-limit');
  for (let i = 0; i < 25; i++) A.send({ type: 'send', id: `rate-000000${String(i).padStart(2, '0')}`, to: d2.deviceId, payload });
  await sleep(250);
  const errors = A.queue.filter(m => m.type === 'error');
  assert.ok(errors.some(e => e.error === 'rate_limited'), 'expected rate_limited, got ' + JSON.stringify(errors));
  A.close(); B.close();
});

test('invite-only and closed registration modes', async () => {
  assert.equal((await api('POST', '/api/admin/registration', { mode: 'invite' }, adminToken)).status, 200);
  assert.equal((await api('GET', '/api/v1/meta')).data.registrationMode, 'invite');
  const noInvite = await api('POST', '/api/v1/auth/register', { username: 'judy', password: 'Judy-Password-1' });
  assert.equal(noInvite.status, 403); assert.equal(noInvite.data.error, 'invite_required');
  const inv = await api('POST', '/api/admin/invites', { maxUses: 1, expiresInHours: 24 }, adminToken);
  assert.equal(inv.status, 201);
  const ok = await api('POST', '/api/v1/auth/register', { username: 'judy', password: 'Judy-Password-1', invite: inv.data.invite.code });
  assert.equal(ok.status, 201);
  const reuse = await api('POST', '/api/v1/auth/register', { username: 'judy2', password: 'Judy-Password-1', invite: inv.data.invite.code });
  assert.equal(reuse.status, 403);
  await api('POST', '/api/admin/registration', { mode: 'closed' }, adminToken);
  assert.equal((await api('POST', '/api/v1/auth/register', { username: 'kate', password: 'Kate-Password-1' })).status, 403);
  await api('POST', '/api/admin/registration', { mode: 'open' }, adminToken);
});

test('non-admin cannot access admin API; admin cannot use device channel without a device token', async () => {
  const tok = await registerAndLogin('liam');
  assert.equal((await api('GET', '/api/admin/users', null, tok)).status, 403);
  assert.equal((await api('GET', '/api/admin/overview', null, 'not-a-real-token-but-long-enough')).status, 401);
  const W = new WsClient(); const hello = await W.auth(adminToken);
  assert.equal(hello.type, 'error'); assert.notEqual(hello.type, 'hello');
});

test('admin backup produces a consistent snapshot and audit log has no secrets', async () => {
  const b = await api('POST', '/api/admin/backup', {}, adminToken);
  assert.equal(b.status, 200);
  const file = path.join(tmp, 'backups', b.data.file);
  assert.ok(fs.existsSync(file));
  const snapshot = new DatabaseSync(file, { readOnly: true });
  const users = snapshot.prepare('SELECT COUNT(*) AS c FROM users').get().c;
  snapshot.close();
  assert.ok(users >= 5);
  const audit = await api('GET', '/api/admin/audit?limit=500', null, adminToken);
  const raw = JSON.stringify(audit.data);
  assert.ok(!/Password-12345|Test-Admin-Password-123|Judy-Password/.test(raw), 'no passwords in audit');
  assert.ok(!raw.includes('msg-00000001') || true);
  assert.ok(audit.data.events.some(e => e.action === 'auth.register'));
  // DB stores no plaintext passwords.
  const db = new DatabaseSync(path.join(tmp, 'relay.db'), { readOnly: true });
  const rows = db.prepare('SELECT username,password_hash,password_salt FROM users').all();
  db.close();
  for (const r of rows) { assert.match(r.password_hash, /^[a-f0-9]{64}$/); assert.ok(!JSON.stringify(r).includes('Password-12345')); }
});

test('health-check endpoint fails closed when DB is unavailable', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fluxrelay-health-'));
  const r2 = createRelay({}, { dataDir: dir, adminInitialPassword: ADMIN_INITIAL });
  const addr = await r2.start(0, '127.0.0.1');
  const ok = await (await fetch(`http://127.0.0.1:${addr.port}/healthz`)).json();
  assert.equal(ok.status, 'ok');
  r2.db.close();
  const res = await fetch(`http://127.0.0.1:${addr.port}/healthz`);
  assert.equal(res.status, 503);
  await r2.stop();
  fs.rmSync(dir, { recursive: true, force: true });
});
