import { createRelay } from './app.mjs';

const relay = createRelay(process.env);
try {
  const addr = await relay.start();
  const scheme = relay.cfg.tlsCertFile && relay.cfg.tlsKeyFile ? 'https' : 'http';
  // No secrets are logged: only bind address, transport and public settings.
  console.log(`FluxShell Relay ${addr.address}:${addr.port} (${scheme}) registration=${relay.cfg.registrationMode}`);
} catch (err) {
  console.error('FluxShell Relay failed to start:', err?.message || err);
  process.exit(1);
}

let stopping = false;
async function shutdown(signal) {
  if (stopping) return; stopping = true;
  console.log(`FluxShell Relay stopping (${signal})`);
  try { await relay.stop(); } catch { /* ignore */ }
  process.exit(0);
}
process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('SIGINT', () => shutdown('SIGINT'));
