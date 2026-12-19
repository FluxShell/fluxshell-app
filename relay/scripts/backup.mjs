#!/usr/bin/env node
// Creates a consistent SQLite snapshot using VACUUM INTO. Usage: node scripts/backup.mjs [dataDir] [outDir]
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

const dataDir = process.argv[2] || process.env.DATA_DIR || './data';
const outDir = process.argv[3] || path.join(dataDir, 'backups');
const dbFile = path.join(dataDir, 'relay.db');
if (!fs.existsSync(dbFile)) { console.error('relay.db not found in ' + dataDir); process.exit(1); }
fs.mkdirSync(outDir, { recursive: true, mode: 0o700 });
const name = `relay-backup-${new Date().toISOString().replace(/[:.]/g, '-')}.db`;
const out = path.join(outDir, name);
const db = new DatabaseSync(dbFile);
try { db.exec(`VACUUM INTO '${out.replaceAll("'", "''")}'`); } finally { db.close(); }
try { fs.chmodSync(out, 0o600); } catch { /* ignore */ }
console.log(out);
