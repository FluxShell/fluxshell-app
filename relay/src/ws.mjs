// Minimal RFC 6455 WebSocket server side implementation (text frames only, client frames must be masked).
// Avoids third-party dependencies; enforces payload limits, fragmentation, ping/pong and close semantics.
import crypto from 'node:crypto';
import { EventEmitter } from 'node:events';

const GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';
const MAX_FRAME = 512 * 1024;

export function acceptKey(key) {
  return crypto.createHash('sha1').update(key + GUID).digest('base64');
}

export function encodeFrame(opcode, payload, fin = true) {
  const len = payload.length;
  let header;
  if (len < 126) { header = Buffer.alloc(2); header[1] = len; }
  else if (len < 65536) { header = Buffer.alloc(4); header[1] = 126; header.writeUInt16BE(len, 2); }
  else { header = Buffer.alloc(10); header[1] = 127; header.writeBigUInt64BE(BigInt(len), 2); }
  header[0] = (fin ? 0x80 : 0) | opcode;
  return Buffer.concat([header, payload]);
}

export class WsConnection extends EventEmitter {
  constructor(socket, { maxPayload = MAX_FRAME, remoteAddress = '' } = {}) {
    super();
    this.socket = socket;
    this.maxPayload = maxPayload;
    this.remoteAddress = remoteAddress;
    this.buffer = Buffer.alloc(0);
    this.fragments = [];
    this.fragmentSize = 0;
    this.fragmentOpcode = 0;
    this.closed = false;
    this.finished = false;
    this.alive = true;
    this.isAliveCheck = true;
    this.data = {};
    socket.on('data', (chunk) => this.#onData(chunk));
    socket.on('close', () => this.#finish());
    socket.on('error', () => this.#finish());
  }

  #finish() {
    if (this.finished) return;
    this.finished = true;
    this.closed = true;
    this.emit('close');
  }

  send(text) {
    if (this.closed) return false;
    try { this.socket.write(encodeFrame(0x1, Buffer.from(String(text), 'utf8'))); return true; }
    catch { this.close(1011); return false; }
  }

  sendJson(obj) { return this.send(JSON.stringify(obj)); }

  ping() { if (!this.closed) { try { this.socket.write(encodeFrame(0x9, Buffer.alloc(0))); } catch { /* ignore */ } } }

  pong(payload = Buffer.alloc(0)) { if (!this.closed) { try { this.socket.write(encodeFrame(0xA, payload)); } catch { /* ignore */ } } }

  close(code = 1000, reason = '') {
    if (this.closed) return;
    try {
      const r = Buffer.from(reason, 'utf8').subarray(0, 120);
      const payload = Buffer.alloc(2 + r.length);
      payload.writeUInt16BE(code, 0); r.copy(payload, 2);
      this.socket.write(encodeFrame(0x8, payload));
    } catch { /* ignore */ }
    this.closed = true;
    try { this.socket.end(); } catch { /* ignore */ }
    this.#finish();
    setTimeout(() => { try { this.socket.destroy(); } catch { /* ignore */ } }, 1000).unref?.();
  }

  #fail(code) { this.close(code); }

  #onData(chunk) {
    if (this.closed) return;
    this.buffer = this.buffer.length ? Buffer.concat([this.buffer, chunk]) : chunk;
    while (!this.closed) {
      const buf = this.buffer;
      if (buf.length < 2) return;
      const b0 = buf[0], b1 = buf[1];
      const fin = (b0 & 0x80) !== 0;
      const rsv = b0 & 0x70;
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let len = b1 & 0x7f;
      let offset = 2;
      if (rsv) return this.#fail(1002);
      if (!masked) return this.#fail(1002); // clients MUST mask
      if (len === 126) { if (buf.length < 4) return; len = buf.readUInt16BE(2); offset = 4; }
      else if (len === 127) {
        if (buf.length < 10) return;
        const big = buf.readBigUInt64BE(2);
        if (big > BigInt(this.maxPayload)) return this.#fail(1009);
        len = Number(big); offset = 10;
      }
      if (len > this.maxPayload) return this.#fail(1009);
      if (buf.length < offset + 4 + len) return;
      const mask = buf.subarray(offset, offset + 4); offset += 4;
      const payload = Buffer.allocUnsafe(len);
      for (let i = 0; i < len; i++) payload[i] = buf[offset + i] ^ mask[i & 3];
      this.buffer = buf.subarray(offset + len);

      const isControl = (opcode & 0x08) !== 0;
      if (isControl) {
        if (!fin || len > 125) return this.#fail(1002);
        if (opcode === 0x8) { // close
          if (!this.closed) { try { this.socket.write(encodeFrame(0x8, payload.subarray(0, 2))); } catch { /* ignore */ } }
          this.closed = true; try { this.socket.end(); } catch { /* ignore */ }
          this.#finish();
          return;
        }
        if (opcode === 0x9) { this.pong(payload); continue; }
        if (opcode === 0xA) { this.alive = true; continue; }
        return this.#fail(1002);
      }
      if (opcode === 0x0) {
        if (!this.fragmentOpcode) return this.#fail(1002);
        this.fragmentSize += len;
        if (this.fragmentSize > this.maxPayload) return this.#fail(1009);
        this.fragments.push(payload);
        if (fin) {
          const full = Buffer.concat(this.fragments);
          const op = this.fragmentOpcode;
          this.fragments = []; this.fragmentSize = 0; this.fragmentOpcode = 0;
          this.#emitMessage(op, full);
        }
        continue;
      }
      if (opcode === 0x1) {
        if (this.fragmentOpcode) return this.#fail(1002);
        if (fin) this.#emitMessage(opcode, payload);
        else { this.fragmentOpcode = opcode; this.fragments = [payload]; this.fragmentSize = len; }
        continue;
      }
      return this.#fail(1003); // binary not supported
    }
  }

  #emitMessage(opcode, payload) {
    if (opcode !== 0x1) return;
    this.alive = true;
    this.emit('message', payload.toString('utf8'));
  }
}

export function handleUpgrade(req, socket, head, options) {
  const key = req.headers['sec-websocket-key'];
  const upgrade = String(req.headers.upgrade || '').toLowerCase();
  if (upgrade !== 'websocket' || !key || req.headers['sec-websocket-version'] !== '13') {
    socket.write('HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n');
    socket.destroy();
    return null;
  }
  const response = [
    'HTTP/1.1 101 Switching Protocols',
    'Upgrade: websocket',
    'Connection: Upgrade',
    `Sec-WebSocket-Accept: ${acceptKey(key)}`,
    '', '',
  ].join('\r\n');
  socket.write(response);
  socket.setNoDelay(true);
  const conn = new WsConnection(socket, options);
  if (head && head.length) socket.emit('data', head);
  return conn;
}
