// FluxShell Relay HTTP/HTTPS application: accounts, MFA, devices, mailbox channel, admin API and admin UI.
import http from 'node:http';
import https from 'node:https';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
import { openDatabase } from './db.mjs';
import { loadConfig } from './config.mjs';
import { createRelayHub } from './relayws.mjs';
import {
  hashPassword, verifyPassword, dummyVerify, randomToken, sha256Hex, newId,
  newTotpSecret, otpauthUri, verifyTotp,
} from './crypto.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PUBLIC_DIR = path.join(__dirname, '..', 'public');
const VERSION = '1.0.1';
const USERNAME_RE = /^[a-zA-Z0-9_.-]{3,32}$/;
const LIMIT_FIELDS = ['max_devices', 'max_connections', 'max_mailbox_bytes', 'max_stored_messages', 'daily_traffic_bytes', 'msg_rate_per_sec'];

class HttpError extends Error {
  constructor(status, code, extra = {}) { super(code); this.status = status; this.code = code; this.extra = extra; }
}

const utcDay = (ms = Date.now()) => new Date(ms).toISOString().slice(0, 10);

export function createRelay(env = process.env, overrides = {}) {
  const cfg = loadConfig(env, overrides);
  const db = openDatabase(cfg.dataDir);
  const counters = { messagesRouted: 0, bytesRouted: 0, rateLimited: 0, expiredMessages: 0, authFailures: 0, startedAt: Date.now() };
  const mfaTickets = new Map(); // ticket -> { userId, expiresAt, attempts }
  const failures = new Map();   // key -> { fails, level, lockedUntil, firstAt, lastAt }
  const logins = new Map();     // username -> mfa pending? (not needed)
  const auditStmt = db.prepare('INSERT INTO audit(ts,actor,action,target,detail) VALUES(?,?,?,?,?)');

  const q = {
    userByName: db.prepare('SELECT * FROM users WHERE username = ?'),
    userById: db.prepare('SELECT * FROM users WHERE id = ?'),
    userCount: db.prepare('SELECT COUNT(*) AS c FROM users'),
    adminCount: db.prepare("SELECT COUNT(*) AS c FROM users WHERE role = 'admin'"),
    insertUser: db.prepare(`INSERT INTO users(id,username,password_hash,password_salt,role,disabled,created_at,max_devices,max_connections,max_mailbox_bytes,max_stored_messages,daily_traffic_bytes,msg_rate_per_sec)
                            VALUES(?,?,?,?,?,0,?,?,?,?,?,?,?)`),
    listUsers: db.prepare('SELECT * FROM users ORDER BY created_at ASC'),
    listAdmins: db.prepare("SELECT id FROM users WHERE role = 'admin'"),
    updateTraffic: db.prepare('UPDATE users SET traffic_day = ?, traffic_used = ? WHERE id = ?'),
    setPassword: db.prepare('UPDATE users SET password_hash = ?, password_salt = ? WHERE id = ?'),
    setMfa: db.prepare('UPDATE users SET mfa_enabled = ?, mfa_secret = ?, mfa_pending_secret = ?, mfa_last_step = -1 WHERE id = ?'),
    setMfaPending: db.prepare('UPDATE users SET mfa_pending_secret = ? WHERE id = ?'),
    setMfaStep: db.prepare('UPDATE users SET mfa_last_step = ? WHERE id = ?'),
    insertSession: db.prepare('INSERT INTO sessions(token_hash,user_id,created_at,expires_at) VALUES(?,?,?,?)'),
    sessionByHash: db.prepare('SELECT s.token_hash,s.user_id,s.expires_at FROM sessions s WHERE s.token_hash = ?'),
    deleteSession: db.prepare('DELETE FROM sessions WHERE token_hash = ?'),
    deleteSessionsOfUser: db.prepare('DELETE FROM sessions WHERE user_id = ?'),
    deleteExpiredSessions: db.prepare('DELETE FROM sessions WHERE expires_at <= ?'),
    inviteByCode: db.prepare('SELECT * FROM invites WHERE code = ?'),
    consumeInvite: db.prepare('UPDATE invites SET uses = uses + 1 WHERE code = ? AND disabled = 0 AND uses < max_uses AND expires_at > ?'),
    insertInvite: db.prepare('INSERT INTO invites(code,created_by,created_at,expires_at,max_uses) VALUES(?,?,?,?,?)'),
    listInvites: db.prepare('SELECT * FROM invites ORDER BY created_at DESC'),
    deviceCountOfUser: db.prepare('SELECT COUNT(*) AS c FROM devices WHERE user_id = ? AND revoked = 0'),
    insertDevice: db.prepare(`INSERT INTO devices(id,user_id,name,platform,app_version,device_key_id,sign_pub,kex_pub,token_hash,created_at,last_seen,revoked)
                              VALUES(?,?,?,?,?,?,?,?,?,?,0,0)`),
    listDevicesOfUser: db.prepare('SELECT id,name,platform,app_version,device_key_id,sign_pub,kex_pub,created_at,last_seen,revoked FROM devices WHERE user_id = ? ORDER BY created_at ASC'),
    allDevices: db.prepare(`SELECT d.id,d.user_id,u.username,d.name,d.platform,d.app_version,d.device_key_id,d.created_at,d.last_seen,d.revoked
                            FROM devices d JOIN users u ON u.id = d.user_id ORDER BY d.created_at DESC LIMIT 500`),
    deviceById: db.prepare('SELECT * FROM devices WHERE id = ?'),
    revokeDevice: db.prepare('UPDATE devices SET revoked = 1 WHERE id = ?'),
    rotateDevice: db.prepare('UPDATE devices SET token_hash = ?, sign_pub = ?, kex_pub = ?, device_key_id = ?, revoked = 0 WHERE id = ?'),
    audit: db.prepare('SELECT id,ts,actor,action,target,detail FROM audit ORDER BY id DESC LIMIT ?'),
  };

  function audit(actor, action, target = '', detail = '') {
    try { auditStmt.run(Date.now(), String(actor).slice(0, 80), String(action).slice(0, 60), String(target).slice(0, 80), String(detail).slice(0, 240)); }
    catch { /* audit must never break requests */ }
    const rowCount = db.prepare('SELECT COUNT(*) AS c FROM audit').get()?.c ?? 0;
    if (rowCount > 50000) db.prepare('DELETE FROM audit WHERE id <= (SELECT MAX(id) FROM audit) - 20000').run();
  }

  function limitsFor(user) {
    return {
      maxDevices: user.max_devices ?? cfg.limits.maxDevices,
      maxConnections: user.max_connections ?? cfg.limits.maxConnections,
      maxMailboxBytes: user.max_mailbox_bytes ?? cfg.limits.maxMailboxBytes,
      maxStoredMessages: user.max_stored_messages ?? cfg.limits.maxStoredMessages,
      dailyTrafficBytes: user.daily_traffic_bytes ?? cfg.limits.dailyTrafficBytes,
      msgRatePerSec: user.msg_rate_per_sec ?? cfg.limits.msgRatePerSec,
      msgBurst: cfg.limits.msgBurst,
    };
  }

  function userById(id) { return q.userById.get(id); }

  function consumeTraffic(userId, bytes) {
    const user = q.userById.get(userId);
    if (!user) return false;
    const limits = limitsFor(user);
    const day = utcDay();
    const used = user.traffic_day === day ? user.traffic_used : 0;
    if (used + bytes > limits.dailyTrafficBytes) return false;
    q.updateTraffic.run(day, used + bytes, userId);
    return true;
  }

  // ---------- bootstrap ----------
  function ensureAdmin() {
    if (q.userCount.get().c > 0) return;
    let password = cfg.adminInitialPassword;
    if (!password || password.length < 12) {
      password = randomToken(18);
      const file = path.join(cfg.dataDir, 'admin-initial-password.txt');
      fs.writeFileSync(file, password + '\n', { mode: 0o600 });
      try { fs.chmodSync(file, 0o600); } catch { /* ignore */ }
    }
    const { salt, hash } = hashPassword(password);
    q.insertUser.run(newId(12), cfg.adminUsername, hash, salt, 'admin', Date.now(), null, null, null, null, null, null);
    audit('system', 'admin.bootstrap', cfg.adminUsername, 'initial administrator created');
  }

  // ---------- auth helpers ----------
  function sessionUser(req) {
    const header = req.headers.authorization || '';
    const m = /^Bearer\s+([A-Za-z0-9_-]{20,200})$/.exec(header);
    if (!m) return null;
    const hash = sha256Hex(m[1]);
    const s = q.sessionByHash.get(hash);
    if (!s || s.expires_at <= Date.now()) return null;
    const user = q.userById.get(s.user_id);
    if (!user || user.disabled) return null;
    return { user, tokenHash: hash };
  }
  function requireUser(req) {
    const s = sessionUser(req);
    if (!s) throw new HttpError(401, 'unauthorized');
    return s;
  }
  function requireAdmin(req) {
    const s = requireUser(req);
    if (s.user.role !== 'admin') throw new HttpError(403, 'forbidden');
    return s;
  }
  function createSession(userId) {
    const token = randomToken(32);
    const now = Date.now();
    q.insertSession.run(sha256Hex(token), userId, now, now + cfg.sessionTtlHours * 3600 * 1000);
    return token;
  }

  function clientIp(req) {
    if (cfg.trustProxy) {
      const xff = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim();
      if (xff) return xff;
    }
    return req.socket.remoteAddress || 'unknown';
  }

  function checkLock(keys) {
    const now = Date.now();
    let until = 0;
    for (const k of keys) { const f = failures.get(k); if (f && f.lockedUntil > now) until = Math.max(until, f.lockedUntil); }
    if (until) throw new HttpError(429, 'locked', { retryAfterSec: Math.ceil((until - now) / 1000) });
  }
  function recordFailure(keys) {
    const now = Date.now();
    counters.authFailures++;
    for (const k of keys) {
      let f = failures.get(k);
      if (!f || now - f.lastAt > 3600_000) f = { fails: 0, level: 0, lockedUntil: 0, lastAt: now };
      f.fails++; f.lastAt = now;
      const threshold = [5, 8, 12, 16][f.level];
      if (threshold !== undefined && f.fails >= threshold) {
        const base = Math.min(cfg.lockoutBaseMs * Math.pow(4, f.level), 3600_000);
        f.lockedUntil = now + base; f.level = Math.min(f.level + 1, 3);
      }
      failures.set(k, f);
    }
    if (failures.size > 20000) { for (const [k, f] of failures) if (now - f.lastAt > 3600_000) failures.delete(k); }
  }
  function clearFailures(keys) { for (const k of keys) failures.delete(k); }

  function validatePassword(password) {
    if (typeof password !== 'string' || password.length < 8 || password.length > 256) throw new HttpError(400, 'weak_password');
  }

  // ---------- HTTP plumbing ----------
  function send(res, status, body, extraHeaders = {}) {
    const isJson = typeof body !== 'string' && !Buffer.isBuffer(body);
    const payload = isJson ? JSON.stringify(body) : body;
    const headers = {
      'X-Content-Type-Options': 'nosniff', 'X-Frame-Options': 'DENY', 'Referrer-Policy': 'no-referrer',
      'Cache-Control': 'no-store', ...extraHeaders,
    };
    if (isJson) headers['Content-Type'] = 'application/json; charset=utf-8';
    res.writeHead(status, headers); res.end(payload);
  }

  function readJson(req, limit = 64 * 1024) {
    return new Promise((resolve, reject) => {
      const chunks = []; let size = 0;
      req.on('data', (c) => {
        size += c.length;
        if (size > limit) { reject(new HttpError(413, 'body_too_large')); req.destroy(); return; }
        chunks.push(c);
      });
      req.on('end', () => {
        if (chunks.length === 0) return resolve({});
        try { const v = JSON.parse(Buffer.concat(chunks).toString('utf8')); resolve(v && typeof v === 'object' && !Array.isArray(v) ? v : {}); }
        catch { reject(new HttpError(400, 'bad_json')); }
      });
      req.on('error', () => reject(new HttpError(400, 'bad_request')));
    });
  }

  const str = (v, max = 128) => typeof v === 'string' ? v.trim().slice(0, max) : '';
  const base64Pub = (v) => typeof v === 'string' && /^[A-Za-z0-9+/]{40,400}={0,2}$/.test(v) ? v : '';
  const optLimit = (v, max) => {
    if (v === undefined || v === null || v === '') return null;
    const n = Number(v);
    if (!Number.isFinite(n) || n < 1) throw new HttpError(400, 'bad_limit');
    return Math.min(Math.floor(n), max);
  };

  // ---------- route handlers ----------
  const routes = [];
  const route = (method, pattern, handler, opts = {}) => routes.push({ method, pattern, handler, ...opts });

  route('GET', /^\/healthz$/, async () => {
    let ok = true; try { db.prepare('SELECT 1 AS x').get(); } catch { ok = false; }
    return { status: ok ? 200 : 503, body: { status: ok ? 'ok' : 'error', db: ok ? 'ok' : 'error', version: VERSION, uptimeSec: Math.floor((Date.now() - counters.startedAt) / 1000) } };
  });
  route('GET', /^\/api\/v1\/meta$/, async () => ({ status: 200, body: { ok: true, version: VERSION, registrationMode: cfg.registrationMode, maxMessageBytes: cfg.maxMessageBytes, mailboxTtlHours: cfg.mailboxTtlHours } }));

  route('POST', /^\/api\/v1\/auth\/register$/, async ({ body, req }) => {
    const ip = clientIp(req);
    const username = str(body.username, 64), password = body.password;
    if (!USERNAME_RE.test(username)) throw new HttpError(400, 'bad_username');
    validatePassword(password);
    if (cfg.registrationMode === 'closed') throw new HttpError(403, 'registration_closed');
    if (cfg.registrationMode === 'invite') {
      const code = str(body.invite, 64);
      const inv = code ? q.inviteByCode.get(code) : null;
      if (!inv || inv.disabled || inv.expires_at <= Date.now() || inv.uses >= inv.max_uses) throw new HttpError(403, 'invite_required');
      const r = q.consumeInvite.run(code, Date.now());
      if (!r.changes) throw new HttpError(403, 'invite_required');
    }
    if (q.userByName.get(username)) throw new HttpError(409, 'username_taken');
    const { salt, hash } = hashPassword(password);
    const id = newId(12);
    q.insertUser.run(id, username, hash, salt, 'user', Date.now(), null, null, null, null, null, null);
    audit(`user:${username}`, 'auth.register', id, `ip=${ip}`);
    return { status: 201, body: { ok: true, userId: id } };
  });

  route('POST', /^\/api\/v1\/auth\/login$/, async ({ body, req }) => {
    const ip = clientIp(req);
    const username = str(body.username, 64), password = typeof body.password === 'string' ? body.password : '';
    const keys = [`u:${username.toLowerCase()}`, `ip:${ip}`];
    checkLock(keys);
    const user = q.userByName.get(username);
    let ok = false;
    if (user) ok = verifyPassword(password, user.password_salt, user.password_hash); else dummyVerify(password);
    if (!ok || user?.disabled) { recordFailure(keys); audit(`user:${username.slice(0, 40)}`, 'auth.login.failed', user?.id || '', `ip=${ip}`); throw new HttpError(401, 'invalid_credentials'); }
    clearFailures(keys);
    if (user.mfa_enabled) {
      const ticket = randomToken(24);
      mfaTickets.set(ticket, { userId: user.id, expiresAt: Date.now() + cfg.mfaTicketTtlSec * 1000, attempts: 0 });
      return { status: 200, body: { ok: true, mfaRequired: true, ticket } };
    }
    const token = createSession(user.id);
    audit(`user:${user.username}`, 'auth.login', user.id, `ip=${ip}`);
    return { status: 200, body: { ok: true, token, user: publicUser(user) } };
  });

  route('POST', /^\/api\/v1\/auth\/login\/mfa$/, async ({ body, req }) => {
    const ip = clientIp(req);
    const ticket = str(body.ticket, 128), code = str(body.code, 12);
    const t = mfaTickets.get(ticket);
    if (!t || t.expiresAt <= Date.now()) { mfaTickets.delete(ticket); throw new HttpError(401, 'mfa_expired'); }
    const keys = [`mfa:${t.userId}`, `ip:${ip}`];
    checkLock(keys);
    const user = q.userById.get(t.userId);
    const step = user && !user.disabled ? verifyTotp(user.mfa_secret, code, { afterStep: user.mfa_last_step }) : null;
    if (step === null) {
      t.attempts++; recordFailure(keys);
      if (t.attempts >= 5) mfaTickets.delete(ticket);
      audit(`user:${user?.username || ''}`, 'auth.mfa.failed', t.userId, `ip=${ip}`);
      throw new HttpError(401, 'invalid_mfa_code');
    }
    q.setMfaStep.run(step, user.id);
    mfaTickets.delete(ticket); clearFailures(keys);
    const token = createSession(user.id);
    audit(`user:${user.username}`, 'auth.login.mfa', user.id, `ip=${ip}`);
    return { status: 200, body: { ok: true, token, user: publicUser(user) } };
  });

  route('POST', /^\/api\/v1\/auth\/logout$/, async ({ req }) => {
    const s = sessionUser(req); if (s) { q.deleteSession.run(s.tokenHash); audit(`user:${s.user.username}`, 'auth.logout', s.user.id, ''); }
    return { status: 200, body: { ok: true } };
  });

  route('GET', /^\/api\/v1\/me$/, async ({ req }) => {
    const { user } = requireUser(req);
    return { status: 200, body: { ok: true, user: publicUser(user), limits: limitsFor(user), registrationMode: cfg.registrationMode } };
  });

  route('POST', /^\/api\/v1\/me\/password$/, async ({ req, body }) => {
    const { user, tokenHash } = requireUser(req);
    const current = typeof body.current === 'string' ? body.current : '';
    if (!verifyPassword(current, user.password_salt, user.password_hash)) throw new HttpError(403, 'invalid_credentials');
    validatePassword(body.password);
    const { salt, hash } = hashPassword(body.password);
    q.setPassword.run(hash, salt, user.id);
    q.deleteSessionsOfUser.run(user.id);
    audit(`user:${user.username}`, 'auth.password.changed', user.id, '');
    const token = createSession(user.id); // issue one fresh session for the caller
    return { status: 200, body: { ok: true, token } };
  });

  // ---- MFA management ----
  route('POST', /^\/api\/v1\/mfa\/enroll$/, async ({ req }) => {
    const { user } = requireUser(req);
    const secret = newTotpSecret();
    q.setMfaPending.run(secret, user.id);
    const uri = otpauthUri('FluxShell', user.username, secret);
    audit(`user:${user.username}`, 'mfa.enroll.started', user.id, '');
    return { status: 200, body: { ok: true, secret, otpauthUri: uri } };
  });
  route('POST', /^\/api\/v1\/mfa\/activate$/, async ({ req, body }) => {
    const { user } = requireUser(req);
    if (!user.mfa_pending_secret) throw new HttpError(400, 'mfa_not_enrolled');
    const step = verifyTotp(user.mfa_pending_secret, str(body.code, 12));
    if (step === null) throw new HttpError(400, 'invalid_mfa_code');
    q.setMfa.run(1, user.mfa_pending_secret, '', user.id);
    q.setMfaStep.run(step, user.id);
    audit(`user:${user.username}`, 'mfa.enabled', user.id, '');
    return { status: 200, body: { ok: true, mfaEnabled: true } };
  });
  route('POST', /^\/api\/v1\/mfa\/disable$/, async ({ req, body }) => {
    const { user } = requireUser(req);
    if (!verifyPassword(typeof body.password === 'string' ? body.password : '', user.password_salt, user.password_hash)) throw new HttpError(403, 'invalid_credentials');
    q.setMfa.run(0, '', '', user.id);
    audit(`user:${user.username}`, 'mfa.disabled', user.id, '');
    return { status: 200, body: { ok: true, mfaEnabled: false } };
  });

  // ---- devices ----
  function publicDevice(d) {
    return { id: d.id, name: d.name, platform: d.platform, appVersion: d.app_version, deviceKeyId: d.device_key_id, signPub: d.sign_pub, kexPub: d.kex_pub, createdAt: d.created_at, lastSeen: d.last_seen, revoked: !!d.revoked };
  }
  route('GET', /^\/api\/v1\/devices$/, async ({ req }) => {
    const { user } = requireUser(req);
    const devices = q.listDevicesOfUser.all(user.id).filter(d => !d.revoked).map(publicDevice);
    return { status: 200, body: { ok: true, devices, limits: limitsFor(user) } };
  });
  route('POST', /^\/api\/v1\/devices$/, async ({ req, body }) => {
    const { user } = requireUser(req);
    const limits = limitsFor(user);
    if (q.deviceCountOfUser.get(user.id).c >= limits.maxDevices) throw new HttpError(409, 'device_limit');
    const name = str(body.name, 64); if (name.length < 1) throw new HttpError(400, 'bad_name');
    const signPub = base64Pub(body.signPub), kexPub = base64Pub(body.kexPub);
    if (!signPub || !kexPub) throw new HttpError(400, 'bad_public_key');
    const id = newId(16); const token = randomToken(32);
    q.insertDevice.run(id, user.id, name, str(body.platform, 24), str(body.appVersion, 32), str(body.deviceKeyId, 64), signPub, kexPub, sha256Hex(token), Date.now());
    audit(`user:${user.username}`, 'device.register', id, `platform=${str(body.platform, 24)}`);
    return { status: 201, body: { ok: true, deviceId: id, deviceToken: token, limits: { maxMessageBytes: cfg.maxMessageBytes, mailboxTtlHours: cfg.mailboxTtlHours } } };
  });
  route('DELETE', /^\/api\/v1\/devices\/([a-f0-9]{8,64})$/, async ({ req, m }) => {
    const { user } = requireUser(req);
    const d = q.deviceById.get(m[1]);
    if (!d || d.user_id !== user.id) throw new HttpError(404, 'not_found');
    q.revokeDevice.run(d.id);
    hub.closeDevice(d.id, 4001, 'revoked');
    audit(`user:${user.username}`, 'device.revoke', d.id, '');
    return { status: 200, body: { ok: true } };
  });
  route('POST', /^\/api\/v1\/devices\/([a-f0-9]{8,64})\/rotate$/, async ({ req, body, m }) => {
    const { user } = requireUser(req);
    const d = q.deviceById.get(m[1]);
    if (!d || d.user_id !== user.id || d.revoked) throw new HttpError(404, 'not_found');
    const signPub = base64Pub(body.signPub), kexPub = base64Pub(body.kexPub);
    if (!signPub || !kexPub) throw new HttpError(400, 'bad_public_key');
    const token = randomToken(32);
    q.rotateDevice.run(sha256Hex(token), signPub, kexPub, str(body.deviceKeyId, 64), d.id);
    hub.closeDevice(d.id, 4001, 'keys_rotated');
    audit(`user:${user.username}`, 'device.rotate', d.id, '');
    return { status: 200, body: { ok: true, deviceId: d.id, deviceToken: token } };
  });
  route('GET', /^\/api\/v1\/directory$/, async ({ req }) => {
    const { user } = requireUser(req);
    const devices = q.listDevicesOfUser.all(user.id).filter(d => !d.revoked).map(d => ({ id: d.id, deviceKeyId: d.device_key_id, name: d.name, platform: d.platform, appVersion: d.app_version, signPub: d.sign_pub, kexPub: d.kex_pub, lastSeen: d.last_seen }));
    return { status: 200, body: { ok: true, devices, selfDeviceIds: [] } };
  });
  route('GET', /^\/api\/v1\/usage$/, async ({ req }) => {
    const { user } = requireUser(req);
    const limits = limitsFor(user);
    const day = utcDay();
    const used = user.traffic_day === day ? user.traffic_used : 0;
    const mail = db.prepare('SELECT COUNT(*) AS c, COALESCE(SUM(size),0) AS bytes FROM mailbox WHERE user_id = ?').get(user.id);
    return { status: 200, body: { ok: true, trafficDay: day, trafficUsed: used, dailyTrafficBytes: limits.dailyTrafficBytes, mailboxMessages: mail.c, mailboxBytes: mail.bytes, maxMailboxBytes: limits.maxMailboxBytes, maxStoredMessages: limits.maxStoredMessages } };
  });

  // ---- admin ----
  function publicUser(u) {
    return { id: u.id, username: u.username, role: u.role, disabled: !!u.disabled, mfaEnabled: !!u.mfa_enabled, createdAt: u.created_at, limits: limitsForRaw(u) };
  }
  function limitsForRaw(u) {
    return { maxDevices: u.max_devices, maxConnections: u.max_connections, maxMailboxBytes: u.max_mailbox_bytes, maxStoredMessages: u.max_stored_messages, dailyTrafficBytes: u.daily_traffic_bytes, msgRatePerSec: u.msg_rate_per_sec };
  }
  route('POST', /^\/api\/admin\/login$/, async ({ body, req }) => {
    const ip = clientIp(req);
    const username = str(body.username, 64), password = typeof body.password === 'string' ? body.password : '';
    const keys = [`u:${username.toLowerCase()}`, `ip:${ip}`];
    checkLock(keys);
    const user = q.userByName.get(username);
    let ok = false;
    if (user) ok = verifyPassword(password, user.password_salt, user.password_hash); else dummyVerify(password);
    if (!ok || !user || user.disabled || user.role !== 'admin') { recordFailure(keys); audit(`user:${username.slice(0, 40)}`, 'admin.login.failed', '', `ip=${ip}`); throw new HttpError(401, 'invalid_credentials'); }
    clearFailures(keys);
    const token = createSession(user.id);
    audit(`user:${user.username}`, 'admin.login', user.id, `ip=${ip}`);
    return { status: 200, body: { ok: true, token, user: publicUser(user) } };
  });
  route('GET', /^\/api\/admin\/overview$/, async ({ req }) => {
    requireAdmin(req);
    return { status: 200, body: { ok: true, ...overview() } };
  });
  route('GET', /^\/api\/admin\/stats$/, async ({ req }) => {
    requireAdmin(req);
    return { status: 200, body: { ok: true, ...overview(), process: processStats() } };
  });

  function overview() {
    const mem = process.memoryUsage();
    let onlineDevices = 0; for (const set of hub.online.values()) if (set.size) onlineDevices++;
    const counts = {
      users: q.userCount.get().c, admins: q.adminCount.get().c,
      devices: db.prepare('SELECT COUNT(*) AS c FROM devices WHERE revoked = 0').get().c,
      mailboxMessages: db.prepare('SELECT COUNT(*) AS c FROM mailbox').get().c,
      mailboxBytes: db.prepare('SELECT COALESCE(SUM(size),0) AS b FROM mailbox').get().b,
      auditRows: db.prepare('SELECT COUNT(*) AS c FROM audit').get().c,
    };
    let mail = 0; try { mail = fs.statSync(path.join(cfg.dataDir, 'relay.db')).size; } catch { /* ignore */ }
    return {
      version: VERSION, registrationMode: cfg.registrationMode, uptimeSec: Math.floor((Date.now() - counters.startedAt) / 1000),
      onlineDevices, counts, mailboxTtlHours: cfg.mailboxTtlHours,
      counters: { ...counters }, system: { rssBytes: mem.rss, heapUsedBytes: mem.heapUsed, loadAvg: os.loadavg(), cpus: os.cpus().length, freeMemBytes: os.freemem(), totalMemBytes: os.totalmem(), dbBytes: mail },
    };
  }
  function processStats() {
    const mem = process.memoryUsage(); const cpu = process.cpuUsage();
    return { memory: mem, cpuUserMs: Math.round(cpu.user / 1000), cpuSystemMs: Math.round(cpu.system / 1000), pid: process.pid, node: process.version };
  }

  route('GET', /^\/api\/admin\/users$/, async ({ req }) => {
    requireAdmin(req);
    const onlineByUser = new Map();
    for (const set of hub.online.values()) for (const c of set) if (c.data) onlineByUser.set(c.data.userId, (onlineByUser.get(c.data.userId) || 0) + 1);
    const users = q.listUsers.all().map(u => ({ ...publicUser(u), effectiveLimits: limitsFor(u), devices: q.deviceCountOfUser.get(u.id).c, onlineConnections: onlineByUser.get(u.id) || 0 }));
    return { status: 200, body: { ok: true, users, defaults: cfg.limits } };
  });
  route('POST', /^\/api\/admin\/users$/, async ({ req, body }) => {
    const admin = requireAdmin(req).user;
    const username = str(body.username, 64);
    if (!USERNAME_RE.test(username)) throw new HttpError(400, 'bad_username');
    validatePassword(body.password);
    const role = body.role === 'admin' ? 'admin' : 'user';
    if (q.userByName.get(username)) throw new HttpError(409, 'username_taken');
    const { salt, hash } = hashPassword(body.password);
    const id = newId(12);
    const L = body.limits || {};
    q.insertUser.run(id, username, hash, salt, role, Date.now(),
      optLimit(L.maxDevices, 100), optLimit(L.maxConnections, 200), optLimit(L.maxMailboxBytes, 1024 ** 3), optLimit(L.maxStoredMessages, 100000), optLimit(L.dailyTrafficBytes, 1024 ** 4), optLimit(L.msgRatePerSec, 10000));
    audit(`admin:${admin.username}`, 'admin.user.create', id, `username=${username} role=${role}`);
    return { status: 201, body: { ok: true, user: publicUser(q.userById.get(id)) } };
  });
  route('PATCH', /^\/api\/admin\/users\/([a-f0-9]{8,64})$/, async ({ req, body, m }) => {
    const admin = requireAdmin(req).user;
    const target = q.userById.get(m[1]); if (!target) throw new HttpError(404, 'not_found');
    const sets = [], vals = [];
    if (body.disabled !== undefined) {
      if (body.disabled && target.id === admin.id) throw new HttpError(400, 'cannot_disable_self');
      if (body.disabled && target.role === 'admin' && q.adminCount.get().c <= 1) throw new HttpError(400, 'last_admin');
      sets.push('disabled = ?'); vals.push(body.disabled ? 1 : 0);
    }
    if (body.role === 'user' || body.role === 'admin') {
      if (body.role === 'user' && target.id === admin.id) throw new HttpError(400, 'cannot_demote_self');
      if (body.role === 'user' && target.role === 'admin' && q.adminCount.get().c <= 1) throw new HttpError(400, 'last_admin');
      sets.push('role = ?'); vals.push(body.role);
    }
    const L = body.limits || {};
    const fieldFor = { maxDevices: ['max_devices', 100], maxConnections: ['max_connections', 200], maxMailboxBytes: ['max_mailbox_bytes', 1024 ** 3], maxStoredMessages: ['max_stored_messages', 100000], dailyTrafficBytes: ['daily_traffic_bytes', 1024 ** 4], msgRatePerSec: ['msg_rate_per_sec', 10000] };
    for (const [key, [field, max]] of Object.entries(fieldFor)) {
      if (key in L) { sets.push(`${field} = ?`); vals.push(optLimit(L[key], max)); }
    }
    if (body.password !== undefined && body.password !== '') {
      validatePassword(body.password);
      const { salt, hash } = hashPassword(body.password);
      sets.push('password_hash = ?', 'password_salt = ?'); vals.push(hash, salt);
    }
    if (sets.length) { vals.push(target.id); db.prepare(`UPDATE users SET ${sets.join(', ')} WHERE id = ?`).run(...vals); }
    if (body.disabled) {
      q.deleteSessionsOfUser.run(target.id);
      for (const set of [...hub.online.values()]) for (const c of [...set]) if (c.data?.userId === target.id) hub.closeDevice(c.data.deviceId, 4001, 'account_disabled');
      db.prepare('UPDATE devices SET revoked = 1 WHERE user_id = ?').run(target.id);
    }
    audit(`admin:${admin.username}`, 'admin.user.update', target.id, `fields=${Object.keys(body).filter(k => k !== 'password').join(',')}`);
    return { status: 200, body: { ok: true, user: publicUser(q.userById.get(target.id)) } };
  });
  route('DELETE', /^\/api\/admin\/users\/([a-f0-9]{8,64})$/, async ({ req, m }) => {
    const admin = requireAdmin(req).user;
    const target = q.userById.get(m[1]); if (!target) throw new HttpError(404, 'not_found');
    if (target.id === admin.id) throw new HttpError(400, 'cannot_delete_self');
    if (target.role === 'admin' && q.adminCount.get().c <= 1) throw new HttpError(400, 'last_admin');
    for (const set of [...hub.online.values()]) for (const c of [...set]) if (c.data?.userId === target.id) hub.closeDevice(c.data.deviceId, 4001, 'account_deleted');
    db.prepare('DELETE FROM mailbox WHERE user_id = ?').run(target.id);
    db.prepare('DELETE FROM users WHERE id = ?').run(target.id);
    audit(`admin:${admin.username}`, 'admin.user.delete', target.id, `username=${target.username}`);
    return { status: 200, body: { ok: true } };
  });

  route('GET', /^\/api\/admin\/invites$/, async ({ req }) => {
    requireAdmin(req);
    return { status: 200, body: { ok: true, invites: q.listInvites.all() } };
  });
  route('POST', /^\/api\/admin\/invites$/, async ({ req, body }) => {
    const admin = requireAdmin(req).user;
    const maxUses = optLimit(body.maxUses ?? 1, 1000) ?? 1;
    const hours = optLimit(body.expiresInHours ?? 72, 24 * 365) ?? 72;
    const code = randomToken(12);
    const now = Date.now();
    q.insertInvite.run(code, admin.id, now, now + hours * 3600_000, maxUses);
    audit(`admin:${admin.username}`, 'admin.invite.create', '', `maxUses=${maxUses} hours=${hours}`);
    return { status: 201, body: { ok: true, invite: { code, maxUses, expiresAt: now + hours * 3600_000 } } };
  });
  route('DELETE', /^\/api\/admin\/invites\/([A-Za-z0-9_-]{8,64})$/, async ({ req, m }) => {
    const admin = requireAdmin(req).user;
    db.prepare('UPDATE invites SET disabled = 1 WHERE code = ?').run(m[1]);
    audit(`admin:${admin.username}`, 'admin.invite.revoke', '', m[1].slice(0, 8) + '…');
    return { status: 200, body: { ok: true } };
  });

  route('GET', /^\/api\/admin\/devices$/, async ({ req }) => {
    requireAdmin(req);
    const devices = q.allDevices.all().map(d => ({ ...d, online: (hub.online.get(d.id)?.size || 0) > 0 }));
    return { status: 200, body: { ok: true, devices } };
  });
  route('POST', /^\/api\/admin\/devices\/([a-f0-9]{8,64})\/revoke$/, async ({ req, m }) => {
    const admin = requireAdmin(req).user;
    const d = q.deviceById.get(m[1]); if (!d) throw new HttpError(404, 'not_found');
    q.revokeDevice.run(d.id); hub.closeDevice(d.id, 4001, 'revoked');
    audit(`admin:${admin.username}`, 'admin.device.revoke', d.id, '');
    return { status: 200, body: { ok: true } };
  });
  route('POST', /^\/api\/admin\/devices\/([a-f0-9]{8,64})\/disconnect$/, async ({ req, m }) => {
    const admin = requireAdmin(req).user;
    const d = q.deviceById.get(m[1]); if (!d) throw new HttpError(404, 'not_found');
    const n = hub.closeDevice(d.id, 4001, 'admin_disconnect');
    audit(`admin:${admin.username}`, 'admin.device.disconnect', d.id, `connections=${n}`);
    return { status: 200, body: { ok: true, closed: n } };
  });

  route('GET', /^\/api\/admin\/audit$/, async ({ req, url }) => {
    requireAdmin(req);
    const limit = Math.min(500, Math.max(1, Number.parseInt(url.searchParams.get('limit') || '100', 10) || 100));
    return { status: 200, body: { ok: true, events: q.audit.all(limit).map(e => ({ id: e.id, ts: e.ts, actor: e.actor, action: e.action, target: e.target, detail: e.detail })) } };
  });

  route('POST', /^\/api\/admin\/registration$/, async ({ req, body }) => {
    const admin = requireAdmin(req).user;
    const mode = String(body.mode || '');
    if (!['open', 'invite', 'closed'].includes(mode)) throw new HttpError(400, 'bad_mode');
    cfg.registrationMode = mode;
    audit(`admin:${admin.username}`, 'admin.registration.mode', '', `mode=${mode}`);
    return { status: 200, body: { ok: true, registrationMode: mode } };
  });

  route('POST', /^\/api\/admin\/backup$/, async ({ req }) => {
    const admin = requireAdmin(req).user;
    const dir = path.join(cfg.dataDir, 'backups'); fs.mkdirSync(dir, { recursive: true, mode: 0o700 });
    const name = `relay-backup-${new Date().toISOString().replace(/[:.]/g, '-')}.db`;
    const file = path.join(dir, name);
    db.exec(`VACUUM INTO '${file.replaceAll("'", "''")}'`);
    try { fs.chmodSync(file, 0o600); } catch { /* ignore */ }
    audit(`admin:${admin.username}`, 'admin.backup', name, '');
    return { status: 200, body: { ok: true, file: name } };
  });

  // ---------- static admin UI ----------
  const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png' };
  function serveStatic(req, res, pathname) {
    let rel = pathname === '/admin' || pathname === '/admin/' ? 'admin.html' : pathname.startsWith('/admin/') ? pathname.slice(7) : null;
    if (!rel) return false;
    rel = path.normalize(rel).replace(/^(\.\.[/\\])+/, '');
    const file = path.join(PUBLIC_DIR, rel);
    if (!file.startsWith(PUBLIC_DIR + path.sep) || !fs.existsSync(file) || !fs.statSync(file).isFile()) return false;
    const data = fs.readFileSync(file);
    send(res, 200, data, {
      'Content-Type': MIME[path.extname(file)] || 'application/octet-stream',
      'Cache-Control': 'no-cache',
      'Content-Security-Policy': "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'",
    });
    return true;
  }

  async function handler(req, res) {
    try {
      const url = new URL(req.url, 'http://relay.local');
      if (req.method === 'GET' && serveStatic(req, res, url.pathname)) return;
      if (req.method === 'GET' && url.pathname === '/') return send(res, 200, { ok: true, service: 'FluxShell Relay', version: VERSION, health: '/healthz', admin: '/admin/' });
      for (const r of routes) {
        if (r.method !== req.method) continue;
        const m = r.pattern.exec(url.pathname);
        if (!m) continue;
        const body = r.method === 'GET' || r.method === 'DELETE' ? {} : await readJson(req);
        const result = await r.handler({ req, res, body, m, url });
        if (result && !res.writableEnded) send(res, result.status || 200, result.body);
        return;
      }
      if (url.pathname.startsWith('/api/')) return send(res, 404, { ok: false, error: 'not_found' });
      send(res, 404, 'Not found', { 'Content-Type': 'text/plain; charset=utf-8' });
    } catch (e) {
      if (res.writableEnded) return;
      if (e instanceof HttpError) {
        const headers = e.extra?.retryAfterSec ? { 'Retry-After': String(e.extra.retryAfterSec) } : {};
        send(res, e.status, { ok: false, error: e.code, ...e.extra }, headers);
      } else {
        audit('system', 'error', '', String(e?.message || e).slice(0, 160));
        send(res, 500, { ok: false, error: 'internal_error' });
      }
    }
  }

  const server = cfg.tlsCertFile && cfg.tlsKeyFile
    ? https.createServer({ cert: fs.readFileSync(cfg.tlsCertFile), key: fs.readFileSync(cfg.tlsKeyFile), minVersion: 'TLSv1.2' }, handler)
    : http.createServer(handler);

  // hub is created after q; handlers reference it lazily through closure.
  const hub = createRelayHub({ cfg, db, audit, limitsFor, userById, counters, consumeTraffic });
  server.on('upgrade', (req, socket, head) => {
    const url = new URL(req.url, 'http://relay.local');
    if (url.pathname !== '/ws/device') { socket.write('HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n'); socket.destroy(); return; }
    hub.attach(req, socket, head);
  });
  server.requestTimeout = 30_000; server.headersTimeout = 15_000;
  if (server.setSecureContext) server.minVersion = 'TLSv1.2';

  const timers = [];
  function start(port = cfg.port, host = cfg.host) {
    ensureAdmin();
    timers.push(setInterval(() => hub.sweep(), 30_000));
    timers.push(setInterval(() => {
      q.deleteExpiredSessions.run(Date.now());
      const now = Date.now();
      for (const [ticket, t] of mfaTickets) if (t.expiresAt <= now) mfaTickets.delete(ticket);
      for (const [k, f] of failures) if (now - f.lastAt > 3600_000 && f.lockedUntil <= now) failures.delete(k);
    }, 60_000));
    for (const t of timers) t.unref?.();
    return new Promise((resolve, reject) => {
      server.once('error', reject);
      server.listen(port, host, () => resolve(server.address()));
    });
  }
  async function stop() {
    for (const t of timers) clearInterval(t);
    for (const set of hub.online.values()) for (const c of [...set]) c.close(1001, 'shutdown');
    await new Promise((resolve) => { server.close(() => resolve()); server.closeAllConnections?.(); setTimeout(resolve, 1500).unref?.(); });
    try { db.close(); } catch { /* ignore */ }
  }

  return { cfg, db, server, hub, start, stop, _internal: { failures, mfaTickets, q } };
}
