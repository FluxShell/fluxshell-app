// WebSocket device channel: authenticated devices exchange opaque E2EE envelopes.
// The relay never decodes, inspects or stores plaintext payloads.
import { handleUpgrade } from './ws.mjs';
import { sha256Hex, newId } from './crypto.mjs';

const AUTH_TIMEOUT_MS = 5000;

export function createRelayHub(ctx) {
  const { cfg, db } = ctx;
  /** deviceId -> Set<WsConnection> */
  const online = new Map();
  const counters = ctx.counters;

  const stmt = {
    deviceByToken: db.prepare('SELECT id,user_id,revoked,last_seen FROM devices WHERE token_hash = ?'),
    touchDevice: db.prepare('UPDATE devices SET last_seen = ? WHERE id = ?'),
    insertMail: db.prepare(`INSERT INTO mailbox(msg_id,user_id,from_device,to_device,payload,size,created_at,expires_at)
                            VALUES(?,?,?,?,?,?,?,?)
                            ON CONFLICT(to_device,msg_id) DO UPDATE SET payload=excluded.payload,size=excluded.size,expires_at=excluded.expires_at`),
    mailById: db.prepare('SELECT msg_id,from_device,payload,created_at FROM mailbox WHERE to_device = ? AND msg_id = ?'),
    deleteMail: db.prepare('DELETE FROM mailbox WHERE to_device = ? AND msg_id = ?'),
    mailForDevice: db.prepare('SELECT msg_id,from_device,payload,created_at FROM mailbox WHERE to_device = ? ORDER BY id ASC LIMIT 500'),
    // counts stored rows, including copies of live-delivered store=true messages that await a "recv" ack
    mailCount: db.prepare('SELECT COUNT(*) AS c, COALESCE(SUM(size),0) AS bytes FROM mailbox WHERE user_id = ?'),
    deleteExpired: db.prepare('DELETE FROM mailbox WHERE expires_at <= ?'),
    deleteExpiredUser: db.prepare('DELETE FROM mailbox WHERE user_id = ? AND expires_at <= ?'),
    deviceOfUser: db.prepare('SELECT id,revoked FROM devices WHERE id = ? AND user_id = ?'),
  };

  function roomOf(deviceId) {
    let set = online.get(deviceId);
    if (!set) { set = new Set(); online.set(deviceId, set); }
    return set;
  }

  function userConnectionCount(userId) {
    let n = 0;
    for (const set of online.values()) for (const c of set) if (c.data?.userId === userId) n++;
    return n;
  }

  function sendToDevice(deviceId, obj) {
    const set = online.get(deviceId);
    if (!set || set.size === 0) return 0;
    let n = 0;
    for (const c of set) if (c.sendJson(obj)) n++;
    return n;
  }

  function closeDevice(deviceId, code = 4001, reason = 'revoked') {
    const set = online.get(deviceId);
    if (!set) return 0;
    let n = 0;
    for (const c of [...set]) {
      try { c.sendJson({ type: 'event', event: 'force-disconnect', reason }); } catch { /* ignore */ }
      c.close(code, reason); n++;
    }
    return n;
  }

  function audit(action, target = '', detail = '', actor = 'device') {
    ctx.audit(actor, action, target, detail);
  }

  function attach(req, socket, head) {
    const conn = handleUpgrade(req, socket, head, { maxPayload: Math.max(cfg.maxMessageBytes + 16 * 1024, 64 * 1024), remoteAddress: req.socket.remoteAddress || '' });
    if (!conn) return;
    let authed = false;
    const authTimer = setTimeout(() => { if (!authed) conn.close(4008, 'auth timeout'); }, AUTH_TIMEOUT_MS);
    authTimer.unref?.();

    conn.on('message', (text) => {
      let msg;
      try { msg = JSON.parse(text); } catch { conn.sendJson({ type: 'error', error: 'bad_json' }); return; }
      if (!msg || typeof msg !== 'object' || Array.isArray(msg)) { conn.sendJson({ type: 'error', error: 'bad_message' }); return; }
      if (!authed) { try { authenticate(msg); } catch (e) { conn.sendJson({ type: 'error', error: 'auth_failed' }); conn.close(4003, 'unauthorized'); } return; }
      try { onMessage(msg); } catch (e) { conn.sendJson({ type: 'error', error: 'internal_error', id: typeof msg.id === 'string' ? msg.id : undefined }); }
    });
    conn.on('close', () => {
      clearTimeout(authTimer);
      if (!conn.data?.deviceId) return;
      const set = online.get(conn.data.deviceId);
      if (set) { set.delete(conn); if (set.size === 0) online.delete(conn.data.deviceId); }
    });

    function authenticate(msg) {
      if (msg.type !== 'auth' || typeof msg.token !== 'string' || msg.token.length < 20 || msg.token.length > 200) {
        conn.sendJson({ type: 'error', error: 'auth_required' }); return;
      }
      const row = stmt.deviceByToken.get(sha256Hex(msg.token));
      if (!row || row.revoked) { authed = true; conn.sendJson({ type: 'error', error: 'unauthorized' }); conn.close(4003, 'unauthorized'); return; }
      const user = ctx.userById(row.user_id);
      if (!user || user.disabled) { authed = true; conn.sendJson({ type: 'error', error: 'unauthorized' }); conn.close(4003, 'unauthorized'); return; }
      const limits = ctx.limitsFor(user);
      if (userConnectionCount(user.id) >= limits.maxConnections) {
        authed = true; conn.sendJson({ type: 'error', error: 'too_many_connections' }); conn.close(4004, 'too_many_connections'); return;
      }
      authed = true; clearTimeout(authTimer);
      conn.data = { deviceId: row.id, userId: user.id, limits, tokens: limits.msgBurst, refillAt: Date.now(), closed: false };
      roomOf(row.id).add(conn);
      stmt.touchDevice.run(Date.now(), row.id);
      audit('device.connect', row.id, '');
      conn.sendJson({
        type: 'hello', deviceId: row.id,
        limits: { maxMessageBytes: cfg.maxMessageBytes, mailboxTtlHours: cfg.mailboxTtlHours, maxMailboxBytes: limits.maxMailboxBytes, maxStoredMessages: limits.maxStoredMessages, dailyTrafficBytes: limits.dailyTrafficBytes },
      });
      // Re-deliver stored envelopes; they stay until the recipient acknowledges with "recv".
      stmt.deleteExpiredUser.run(user.id, Date.now());
      for (const m of stmt.mailForDevice.all(row.id)) {
        conn.sendJson({ type: 'deliver', id: m.msg_id, from: m.from_device, payload: m.payload, ts: m.created_at, stored: true });
      }
    }

    function allowMessage() {
      const d = conn.data; const now = Date.now();
      const elapsed = Math.max(0, now - d.refillAt) / 1000;
      d.tokens = Math.min(d.limits.msgBurst, d.tokens + elapsed * d.limits.msgRatePerSec);
      d.refillAt = now;
      if (d.tokens < 1) return false;
      d.tokens -= 1; return true;
    }

    function onMessage(msg) {
      const d = conn.data;
      if (msg.type === 'ping') { conn.sendJson({ type: 'pong', ts: msg.ts, serverTs: Date.now() }); return; }
      if (msg.type === 'pull') {
        stmt.deleteExpiredUser.run(d.userId, Date.now());
        for (const m of stmt.mailForDevice.all(d.deviceId)) {
          conn.sendJson({ type: 'deliver', id: m.msg_id, from: m.from_device, payload: m.payload, ts: m.created_at, stored: true });
        }
        return;
      }
      if (msg.type === 'recv') {
        if (typeof msg.id !== 'string' || msg.id.length > 96) { conn.sendJson({ type: 'error', error: 'bad_id' }); return; }
        stmt.deleteMail.run(d.deviceId, msg.id);
        return;
      }
      if (msg.type !== 'send') { conn.sendJson({ type: 'error', error: 'unknown_type' }); return; }
      const id = typeof msg.id === 'string' ? msg.id : '';
      const to = typeof msg.to === 'string' ? msg.to : '';
      const payload = typeof msg.payload === 'string' ? msg.payload : '';
      if (!/^[A-Za-z0-9_-]{8,96}$/.test(id) || !/^[A-Za-z0-9]{8,64}$/.test(to)) { conn.sendJson({ type: 'error', error: 'bad_route', id }); return; }
      if (!/^[A-Za-z0-9+/_-]+={0,2}$/.test(payload) || payload.length === 0) { conn.sendJson({ type: 'error', error: 'bad_payload', id }); return; }
      if (!allowMessage()) { conn.sendJson({ type: 'error', error: 'rate_limited', id }); counters.rateLimited++; return; }
      const size = Math.floor(payload.length * 3 / 4);
      if (size > cfg.maxMessageBytes) { conn.sendJson({ type: 'error', error: 'message_too_large', id }); return; }
      if (to === d.deviceId) { conn.sendJson({ type: 'error', error: 'bad_route', id }); return; }
      const target = stmt.deviceOfUser.get(to, d.userId);
      if (!target || target.revoked) { conn.sendJson({ type: 'error', error: 'unknown_device', id }); return; }
      if (!ctx.consumeTraffic(d.userId, size)) { conn.sendJson({ type: 'error', error: 'quota_exceeded', id }); return; }
      counters.messagesRouted++; counters.bytesRouted += size;
      const now = Date.now();
      const wantStore = msg.store === true;
      const live = sendToDevice(to, { type: 'deliver', id, from: d.deviceId, payload, ts: now, stored: false });
      if (live > 0 && !wantStore) { conn.sendJson({ type: 'ack', id, delivered: true, stored: false }); return; }
      if (!wantStore) { conn.sendJson({ type: 'ack', id, delivered: false, stored: false }); return; }
      // store=true is at-least-once: keep a copy in the mailbox until the recipient acknowledges with "recv",
      // even if a live socket accepted the frame (covers half-closed connections and reconnects).
      stmt.deleteExpiredUser.run(d.userId, now);
      const usage = stmt.mailCount.get(d.userId);
      const existing = stmt.mailById.get(to, id);
      if (!existing) {
        if (usage.c >= d.limits.maxStoredMessages || usage.bytes + size > d.limits.maxMailboxBytes) {
          conn.sendJson({ type: 'error', error: 'mailbox_quota', id }); return;
        }
      }
      const expiresAt = now + cfg.mailboxTtlHours * 3600 * 1000;
      stmt.insertMail.run(id, d.userId, d.deviceId, to, payload, size, now, expiresAt);
      conn.sendJson({ type: 'ack', id, delivered: live > 0, stored: true });
    }
  }

  function sweep() {
    const res = stmt.deleteExpired.run(Date.now());
    if (res.changes) counters.expiredMessages += Number(res.changes);
    for (const [deviceId, set] of [...online.entries()]) {
      for (const c of [...set]) {
        if (!c.alive) { c.close(4000, 'timeout'); continue; }
        c.alive = false; c.ping();
      }
      if (set.size === 0) online.delete(deviceId);
    }
  }

  return { attach, closeDevice, sendToDevice, userConnectionCount, sweep, online };
}

export function wsMessageId() { return newId(12); }
