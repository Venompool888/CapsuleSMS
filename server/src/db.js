import { mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { randomBytes, randomUUID } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import { hashPassword, normalizeUsername, randomToken, tokenHash, userError } from "./security.js";

export const RECEIVE_ONLY_PLATFORM = "fluidcapsule-android";
export const DEFAULT_MAX_DEVICES_PER_USER = 32;
// Retain acknowledged message tombstones (with ciphertext already wiped to 'null') longer than
// the client's remote-send acceptance window (30 min max age + 5 min future skew = 35 min)
// so UNIQUE(event_id, target_device_id) blocks server-level replay across that entire window.
export const ACK_DEDUPE_RETENTION_MS = 40 * 60 * 1000;

export function openDatabase(path) {
  if (path !== ":memory:") mkdirSync(dirname(path), { recursive: true });
  const db = new DatabaseSync(path, { timeout: 5000 });
  db.exec(`
    PRAGMA foreign_keys = ON;
    PRAGMA journal_mode = WAL;
    PRAGMA synchronous = NORMAL;
    CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY,
      username TEXT NOT NULL UNIQUE,
      password_hash TEXT NOT NULL,
      role TEXT NOT NULL CHECK (role IN ('admin', 'user')),
      enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
      created_at INTEGER NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS sessions (
      token_hash TEXT PRIMARY KEY,
      user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      csrf_token TEXT NOT NULL,
      expires_at INTEGER NOT NULL,
      created_at INTEGER NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS devices (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      name TEXT NOT NULL,
      platform TEXT NOT NULL,
      token_hash TEXT NOT NULL UNIQUE,
      public_key TEXT,
      enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
      last_seen_at INTEGER,
      created_at INTEGER NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS enrollments (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      code_hash TEXT NOT NULL UNIQUE,
      created_by TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      expires_at INTEGER NOT NULL,
      used_at INTEGER,
      created_at INTEGER NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS sync_routes (
      source_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
      target_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
      allow_remote_send INTEGER NOT NULL DEFAULT 0 CHECK (allow_remote_send IN (0, 1)),
      created_at INTEGER NOT NULL,
      PRIMARY KEY (source_device_id, target_device_id),
      CHECK (source_device_id <> target_device_id)
    ) STRICT;
    CREATE TABLE IF NOT EXISTS message_deliveries (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      event_id TEXT NOT NULL,
      source_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
      target_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
      envelope TEXT NOT NULL,
      created_at INTEGER NOT NULL,
      expires_at INTEGER NOT NULL,
      acknowledged_at INTEGER,
      UNIQUE (event_id, target_device_id)
    ) STRICT;
  `);

  // Idempotent migration for databases created before allow_remote_send was added.
  const routeColumns = db.prepare("PRAGMA table_info(sync_routes)").all();
  if (!routeColumns.some((column) => column.name === "allow_remote_send")) {
    db.exec(`
      ALTER TABLE sync_routes
      ADD COLUMN allow_remote_send INTEGER NOT NULL DEFAULT 0 CHECK (allow_remote_send IN (0, 1));
    `);
  }

  db.exec(`
    CREATE INDEX IF NOT EXISTS message_target_cursor
      ON message_deliveries(target_device_id, id);
    CREATE INDEX IF NOT EXISTS message_deliveries_expires_at
      ON message_deliveries(expires_at);
    CREATE INDEX IF NOT EXISTS message_deliveries_acknowledged_at
      ON message_deliveries(acknowledged_at);
    CREATE INDEX IF NOT EXISTS sessions_expires_at
      ON sessions(expires_at);
    CREATE INDEX IF NOT EXISTS enrollments_expires_at
      ON enrollments(expires_at);
    CREATE INDEX IF NOT EXISTS devices_user_id
      ON devices(user_id);
  `);
  return db;
}

export async function ensureAdmin(db, username, password) {
  const normalized = normalizeUsername(username);
  const existing = db.prepare("SELECT id, role FROM users WHERE username = ?").get(normalized);
  if (existing) {
    if (existing.role !== "admin") throw new Error("ADMIN_USERNAME 已被普通用户占用");
    return { created: false, id: existing.id };
  }
  const id = randomUUID();
  db.prepare(`
    INSERT INTO users (id, username, password_hash, role, enabled, created_at)
    VALUES (?, ?, ?, 'admin', 1, ?)
  `).run(id, normalized, await hashPassword(password), Date.now());
  return { created: true, id };
}

export async function createUser(db, { username, password, role = "user" }) {
  const id = randomUUID();
  try {
    db.prepare(`
      INSERT INTO users (id, username, password_hash, role, enabled, created_at)
      VALUES (?, ?, ?, ?, 1, ?)
    `).run(id, normalizeUsername(username), await hashPassword(password), role, Date.now());
  } catch (error) {
    if (/UNIQUE constraint failed: users\.username/.test(error.message)) throw userError("这个用户名已被使用");
    throw error;
  }
  return id;
}

export function createSession(db, userId, ttlMs) {
  const token = randomToken();
  const csrf = randomToken(24);
  const now = Date.now();
  db.prepare(`
    INSERT INTO sessions (token_hash, user_id, csrf_token, expires_at, created_at)
    VALUES (?, ?, ?, ?, ?)
  `).run(tokenHash(token), userId, csrf, now + ttlMs, now);
  return { token, csrf, expiresAt: now + ttlMs };
}

export function validateDeviceInput({ name, platform = "android", publicKey = null }) {
  return {
    name: cleanDeviceName(name),
    platform: cleanPlatform(platform),
    publicKey: cleanPublicKey(publicKey),
  };
}

export function createDevice(
  db,
  { userId, name, platform, publicKey = null, maxDevicesPerUser = DEFAULT_MAX_DEVICES_PER_USER },
) {
  const validated = validateDeviceInput({ name, platform, publicKey });
  const id = randomUUID();
  const token = randomToken();
  const now = Date.now();
  db.exec("BEGIN IMMEDIATE");
  try {
    assertActiveDeviceCap(db, userId, maxDevicesPerUser);
    db.prepare(`
      INSERT INTO devices (id, user_id, name, platform, token_hash, public_key, created_at)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).run(id, userId, validated.name, validated.platform, tokenHash(token), validated.publicKey, now);
    db.exec("COMMIT");
    return { id, token, createdAt: now };
  } catch (error) {
    db.exec("ROLLBACK");
    throw error;
  }
}

export function createEnrollment(db, { userId, createdBy, ttlMs = 10 * 60 * 1000 }) {
  const id = randomUUID();
  const code = `${friendlyCode(4)}-${friendlyCode(4)}`;
  const now = Date.now();
  db.prepare(`
    INSERT INTO enrollments (id, user_id, code_hash, created_by, expires_at, created_at)
    VALUES (?, ?, ?, ?, ?, ?)
  `).run(id, userId, tokenHash(code), createdBy, now + ttlMs, now);
  return { id, code, expiresAt: now + ttlMs };
}

export function consumeEnrollment(db, code) {
  const now = Date.now();
  db.exec("BEGIN IMMEDIATE");
  try {
    const enrollment = db.prepare(`
      SELECT e.* FROM enrollments e
      JOIN users u ON u.id = e.user_id
      WHERE e.code_hash = ? AND e.used_at IS NULL AND e.expires_at > ? AND u.enabled = 1
    `).get(tokenHash(String(code ?? "").trim().toUpperCase()), now);
    if (!enrollment) {
      db.exec("ROLLBACK");
      return null;
    }
    db.prepare("UPDATE enrollments SET used_at = ? WHERE id = ?").run(now, enrollment.id);
    db.exec("COMMIT");
    return enrollment;
  } catch (error) {
    db.exec("ROLLBACK");
    throw error;
  }
}

// Validates all device inputs, account enabled status, and active device cap before burning
// the one-time enrollment code so a malformed request or disabled user never wastes the code.
export function enrollDevice(
  db,
  { code, name, platform = "android", publicKey = null, maxDevicesPerUser = DEFAULT_MAX_DEVICES_PER_USER },
) {
  const validated = validateDeviceInput({ name, platform, publicKey });
  const codeHash = tokenHash(String(code ?? "").trim().toUpperCase());
  const now = Date.now();
  const deviceId = randomUUID();
  const token = randomToken();
  db.exec("BEGIN IMMEDIATE");
  try {
    const row = db.prepare(`
      SELECT e.id AS enrollment_id, u.id, u.username, u.role, u.enabled
      FROM enrollments e
      JOIN users u ON u.id = e.user_id
      WHERE e.code_hash = ? AND e.used_at IS NULL AND e.expires_at > ?
    `).get(codeHash, now);
    if (!row) {
      db.exec("ROLLBACK");
      return { status: "invalid_enrollment" };
    }
    if (!row.enabled) {
      db.exec("ROLLBACK");
      return { status: "user_disabled" };
    }
    assertActiveDeviceCap(db, row.id, maxDevicesPerUser);
    db.prepare("UPDATE enrollments SET used_at = ? WHERE id = ?").run(now, row.enrollment_id);
    db.prepare(`
      INSERT INTO devices (id, user_id, name, platform, token_hash, public_key, created_at)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).run(deviceId, row.id, validated.name, validated.platform, tokenHash(token), validated.publicKey, now);
    db.exec("COMMIT");
    return {
      status: "ok",
      user: { id: row.id, username: row.username, role: row.role, enabled: row.enabled },
      device: { id: deviceId, token, createdAt: now },
    };
  } catch (error) {
    db.exec("ROLLBACK");
    throw error;
  }
}

export function replaceRoutes(db, userId, deviceId, pushTo, receiveFrom, allowRemoteSendFrom = []) {
  const devices = db.prepare(
    "SELECT id, platform FROM devices WHERE user_id = ? AND enabled = 1",
  ).all(userId);
  const allowed = new Set(devices.map(({ id }) => id));
  const sources = new Set(devices.filter(({ platform }) => platform !== RECEIVE_ONLY_PLATFORM)
    .map(({ id }) => id));
  if (!allowed.has(deviceId)) throw userError("设备不存在或已停用");
  const outgoing = sources.has(deviceId) ? uniqueDeviceIds(pushTo, allowed, deviceId) : [];
  const outgoingSet = new Set(outgoing);
  const incoming = uniqueDeviceIds(receiveFrom, sources, deviceId);
  // Explicit opt-in only: a device can only authorize remote send from a peer that it actively
  // pushes to and that is not a receive-only client.
  const allowRemoteSet = sources.has(deviceId)
    ? new Set(uniqueDeviceIds(allowRemoteSendFrom, sources, deviceId).filter((id) => outgoingSet.has(id)))
    : new Set();
  const now = Date.now();
  db.exec("BEGIN IMMEDIATE");
  try {
    // Preserve each peer source's existing allow_remote_send decision on retained incoming routes.
    // A receiving device can drop an incoming route, but can never grant itself remote-send rights.
    const preservedIncoming = new Map(
      db.prepare("SELECT source_device_id, allow_remote_send FROM sync_routes WHERE target_device_id = ?")
        .all(deviceId)
        .map((row) => [row.source_device_id, row.allow_remote_send ? 1 : 0]),
    );
    db.prepare("DELETE FROM sync_routes WHERE source_device_id = ?").run(deviceId);
    db.prepare("DELETE FROM sync_routes WHERE target_device_id = ?").run(deviceId);
    const insert = db.prepare(`
      INSERT OR IGNORE INTO sync_routes (source_device_id, target_device_id, allow_remote_send, created_at)
      VALUES (?, ?, ?, ?)
    `);
    for (const target of outgoing) {
      insert.run(deviceId, target, allowRemoteSet.has(target) ? 1 : 0, now);
    }
    for (const source of incoming) {
      insert.run(source, deviceId, preservedIncoming.get(source) ?? 0, now);
    }
    db.exec("COMMIT");
  } catch (error) {
    db.exec("ROLLBACK");
    throw error;
  }
}

export function cleanExpired(db, options = {}) {
  const now = options.now ?? Date.now();
  const ackRetentionMs = options.ackRetentionMs ?? ACK_DEDUPE_RETENTION_MS;
  const ackCutoff = now - ackRetentionMs;
  db.prepare("DELETE FROM sessions WHERE expires_at <= ?").run(now);
  db.prepare("DELETE FROM enrollments WHERE expires_at <= ? OR used_at IS NOT NULL").run(now);
  db.prepare(`
    DELETE FROM message_deliveries
    WHERE (acknowledged_at IS NULL AND expires_at <= ?)
       OR (acknowledged_at IS NOT NULL AND acknowledged_at <= ?)
  `).run(now, ackCutoff);
  if (options.checkpoint) {
    db.exec("PRAGMA wal_checkpoint(PASSIVE)");
  }
}

function assertActiveDeviceCap(db, userId, maxDevicesPerUser) {
  const activeCount = db.prepare(
    "SELECT COUNT(*) AS count FROM devices WHERE user_id = ? AND enabled = 1",
  ).get(userId).count;
  if (activeCount >= maxDevicesPerUser) {
    throw userError(
      `该账号最多连接 ${maxDevicesPerUser} 台活跃设备，请先撤销不再使用的设备`,
      409,
      "device_limit_reached",
    );
  }
}

function uniqueDeviceIds(values, allowed, self) {
  const list = Array.isArray(values) ? values : values == null ? [] : [values];
  return [...new Set(list.map(String))].filter((id) => id !== self && allowed.has(id));
}

function cleanDeviceName(value) {
  const name = String(value ?? "").trim();
  if (name.length < 1 || name.length > 64) throw userError("设备名称长度必须为 1–64 个字符");
  return name;
}

function cleanPlatform(value) {
  const platform = String(value ?? "android").trim().toLowerCase();
  if (!/^[a-z0-9._-]{1,32}$/.test(platform)) throw userError("设备平台格式无效");
  return platform;
}

function cleanPublicKey(value) {
  if (value == null || value === "") return null;
  const key = String(value);
  if (key.length > 4096) throw userError("设备公钥过长");
  return key;
}

function friendlyCode(length) {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  return [...randomBytes(length)].map((byte) => alphabet[byte % alphabet.length]).join("");
}
