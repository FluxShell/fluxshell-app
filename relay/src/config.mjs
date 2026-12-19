// Relay configuration. All secrets come from the environment / generated .env,
// never from source code.

const bool = (v, d = false) => v === undefined ? d : /^(1|true|yes|on)$/i.test(String(v));
const int = (v, d, min = 0, max = Number.MAX_SAFE_INTEGER) => {
  const n = Number.parseInt(v ?? '', 10);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : d;
};

export const DEFAULT_LIMITS = Object.freeze({
  maxDevices: 5,
  maxConnections: 8,
  maxMailboxBytes: 20 * 1024 * 1024,
  maxStoredMessages: 1000,
  dailyTrafficBytes: 512 * 1024 * 1024,
  msgRatePerSec: 40,
  msgBurst: 120,
});

export function loadConfig(env = process.env, overrides = {}) {
  const registrationMode = ['open', 'invite', 'closed'].includes(String(env.REGISTRATION_MODE || '').toLowerCase())
    ? String(env.REGISTRATION_MODE).toLowerCase()
    : 'closed';
  const cfg = {
    host: env.HOST || '127.0.0.1',
    port: int(env.PORT, 8080, 0, 65535),
    dataDir: env.DATA_DIR || './data',
    registrationMode,
    adminUsername: env.ADMIN_USERNAME || 'admin',
    adminInitialPassword: env.ADMIN_INITIAL_PASSWORD || '',
    mailboxTtlHours: int(env.MAILBOX_TTL_HOURS, 168, 1, 24 * 90),
    maxMessageBytes: int(env.MAX_MESSAGE_BYTES, 256 * 1024, 4096, 4 * 1024 * 1024),
    sessionTtlHours: int(env.SESSION_TTL_HOURS, 168, 1, 24 * 365),
    mfaTicketTtlSec: int(env.MFA_TICKET_TTL_SEC, 300, 30, 3600),
    trustProxy: bool(env.TRUST_PROXY, false),
    tlsCertFile: env.TLS_CERT_FILE || '',
    tlsKeyFile: env.TLS_KEY_FILE || '',
    lockoutBaseMs: int(env.LOCKOUT_BASE_MS, 30_000, 100, 3_600_000),
    limits: { ...DEFAULT_LIMITS },
    ...overrides,
  };
  // Optional global limit overrides via environment (apply to new users as defaults).
  cfg.limits = {
    maxDevices: int(env.DEFAULT_MAX_DEVICES, DEFAULT_LIMITS.maxDevices, 1, 100),
    maxConnections: int(env.DEFAULT_MAX_CONNECTIONS, DEFAULT_LIMITS.maxConnections, 1, 200),
    maxMailboxBytes: int(env.DEFAULT_MAX_MAILBOX_BYTES, DEFAULT_LIMITS.maxMailboxBytes, 1024, 1024 * 1024 * 1024),
    maxStoredMessages: int(env.DEFAULT_MAX_STORED_MESSAGES, DEFAULT_LIMITS.maxStoredMessages, 1, 100000),
    dailyTrafficBytes: int(env.DEFAULT_DAILY_TRAFFIC_BYTES, DEFAULT_LIMITS.dailyTrafficBytes, 1024, 1024 * 1024 * 1024 * 1024),
    msgRatePerSec: int(env.DEFAULT_MSG_RATE_PER_SEC, DEFAULT_LIMITS.msgRatePerSec, 1, 10000),
    msgBurst: int(env.DEFAULT_MSG_BURST, DEFAULT_LIMITS.msgBurst, 1, 100000),
    ...(overrides.limits || {}),
  };
  return cfg;
}
