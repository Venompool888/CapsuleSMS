import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { after, before, test } from "node:test";
import { createApp } from "../src/app.js";
import { createUser, openDatabase } from "../src/db.js";

test("openDatabase idempotently migrates legacy SQLite DB missing allow_remote_send column", () => {
  const dir = mkdtempSync(join(tmpdir(), "capsule-migrate-"));
  const dbPath = join(dir, "legacy.sqlite");
  try {
    const legacy = new DatabaseSync(dbPath);
    legacy.exec(`
      PRAGMA foreign_keys = ON;
      CREATE TABLE users (
        id TEXT PRIMARY KEY,
        username TEXT NOT NULL UNIQUE,
        password_hash TEXT NOT NULL,
        role TEXT NOT NULL CHECK (role IN ('admin', 'user')),
        enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
        created_at INTEGER NOT NULL
      ) STRICT;
      CREATE TABLE devices (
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
      CREATE TABLE sync_routes (
        source_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
        target_device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
        created_at INTEGER NOT NULL,
        PRIMARY KEY (source_device_id, target_device_id),
        CHECK (source_device_id <> target_device_id)
      ) STRICT;
      INSERT INTO users VALUES ('u1', 'legacy-user', 'hash', 'user', 1, 1000);
      INSERT INTO devices VALUES ('d1', 'u1', 'Phone', 'android-16', 'tok1', NULL, 1, NULL, 1000);
      INSERT INTO devices VALUES ('d2', 'u1', 'Tablet', 'android-16', 'tok2', NULL, 1, NULL, 1000);
      INSERT INTO sync_routes VALUES ('d1', 'd2', 1000);
    `);
    legacy.close();

    // First open adds allow_remote_send defaulting to 0 for existing routes.
    const migrated = openDatabase(dbPath);
    try {
      const cols = migrated.prepare("PRAGMA table_info(sync_routes)").all();
      assert.ok(cols.some((c) => c.name === "allow_remote_send"));
      const row = migrated.prepare(
        "SELECT source_device_id, target_device_id, allow_remote_send FROM sync_routes",
      ).get();
      assert.equal(row.source_device_id, "d1");
      assert.equal(row.target_device_id, "d2");
      assert.equal(row.allow_remote_send, 0);
    } finally {
      migrated.close();
    }

    // Second open must be idempotent.
    const reopened = openDatabase(dbPath);
    try {
      const row = reopened.prepare("SELECT allow_remote_send FROM sync_routes WHERE source_device_id = 'd1'").get();
      assert.equal(row.allow_remote_send, 0);
    } finally {
      reopened.close();
    }
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

const db = openDatabase(":memory:");
let app;
let server;
let baseUrl;

before(async () => {
  await createUser(db, { username: "route-owner", password: "correct-horse-battery-staple" });
  await createUser(db, { username: "other-owner", password: "another-horse-battery-staple" });
  app = createApp({
    db,
    config: {
      publicBaseUrl: "http://127.0.0.1",
      sessionTtlMs: 60 * 60 * 1000,
      messageTtlMs: 24 * 60 * 60 * 1000,
      allowInsecureHttp: true,
      trustProxy: false,
      cleanupIntervalMs: 0,
    },
  });
  server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  baseUrl = `http://127.0.0.1:${server.address().port}`;
});

after(async () => {
  app.closeWaiters();
  server.closeIdleConnections();
  await new Promise((resolve) => server.close(resolve));
  db.close();
});

test("allow_remote_send enforces explicit opt-in, prevents receiver self-escalation, and preserves peer grants", async () => {
  const phone = await connect("route-owner", "correct-horse-battery-staple", "SIM Phone", "android-17");
  const tablet = await connect("route-owner", "correct-horse-battery-staple", "Main Tablet", "android-16");
  const spare = await connect("route-owner", "correct-horse-battery-staple", "Spare Phone", "android-15");
  const capsule = await connect("route-owner", "correct-horse-battery-staple", "FluidCapsule", "fluidcapsule-android");
  const stranger = await connect("other-owner", "another-horse-battery-staple", "Stranger Phone", "android-17");

  // 1. Phone pushes to Tablet and FluidCapsule without allowRemoteSendFrom -> default empty (false).
  const initial = await api(phone.deviceToken, "/api/v1/sync-routes", {
    method: "PUT",
    body: { pushTo: [tablet.deviceId, capsule.deviceId], receiveFrom: [] },
  });
  assert.deepEqual(initial.pushTo.sort(), [tablet.deviceId, capsule.deviceId].sort());
  assert.deepEqual(initial.allowRemoteSendFrom, []);
  assert.deepEqual(initial.canRemoteSendTo, []);

  // Forward-direction targeted send along an active pushTo route is allowed.
  const forward = await api(phone.deviceToken, "/api/v1/messages", {
    method: "POST",
    body: {
      eventId: "forward-targeted-0001",
      targetDeviceId: tablet.deviceId,
      envelope: { algorithm: "test-only", ciphertext: "forward" },
    },
    expectedStatus: 202,
  });
  assert.deepEqual(forward.acceptedTargets, [tablet.deviceId]);

  // Reverse-direction targeted send from Tablet to Phone is denied by default.
  const denied = await api(tablet.deviceToken, "/api/v1/messages", {
    method: "POST",
    body: {
      eventId: "reverse-denied-0001",
      targetDeviceId: phone.deviceId,
      envelope: { algorithm: "test-only", ciphertext: "send-sms" },
    },
    expectedStatus: 403,
  });
  assert.equal(denied.error, "target_not_authorized");

  // Cross-account targetDeviceId returns the same 403 target_not_authorized error (no enumeration).
  const crossAccount = await api(tablet.deviceToken, "/api/v1/messages", {
    method: "POST",
    body: {
      eventId: "cross-account-0001",
      targetDeviceId: stranger.deviceId,
      envelope: { algorithm: "test-only", ciphertext: "cross" },
    },
    expectedStatus: 403,
  });
  assert.equal(crossAccount.error, "target_not_authorized");

  // 2. Tablet CANNOT self-escalate by passing Phone in its own allowRemoteSendFrom or receiveFrom.
  const selfEscalate = await api(tablet.deviceToken, "/api/v1/sync-routes", {
    method: "PUT",
    body: { pushTo: [], receiveFrom: [phone.deviceId], allowRemoteSendFrom: [phone.deviceId] },
  });
  assert.deepEqual(selfEscalate.allowRemoteSendFrom, []);
  assert.deepEqual(selfEscalate.canRemoteSendTo, []);
  await api(tablet.deviceToken, "/api/v1/messages", {
    method: "POST",
    body: {
      eventId: "reverse-still-denied-0002",
      targetDeviceId: phone.deviceId,
      envelope: { algorithm: "test-only", ciphertext: "send-sms" },
    },
    expectedStatus: 403,
  });

  // 3. Phone explicitly opts in Tablet (and tries FluidCapsule + Spare, which must be ignored).
  const granted = await api(phone.deviceToken, "/api/v1/sync-routes", {
    method: "PUT",
    body: {
      pushTo: [tablet.deviceId, capsule.deviceId],
      receiveFrom: [],
      allowRemoteSendFrom: [tablet.deviceId, capsule.deviceId, spare.deviceId],
    },
  });
  // Only Tablet is both in pushTo and non-receive-only.
  assert.deepEqual(granted.allowRemoteSendFrom, [tablet.deviceId]);
  const tabletState = await api(tablet.deviceToken, "/api/v1/devices");
  assert.deepEqual(tabletState.canRemoteSendTo, [phone.deviceId]);
  assert.deepEqual((await api(capsule.deviceToken, "/api/v1/devices")).canRemoteSendTo, []);

  // 4. Tablet saving its own routes (adding Spare to receiveFrom) MUST preserve Phone's grant!
  const tabletUpdated = await api(tablet.deviceToken, "/api/v1/sync-routes", {
    method: "PUT",
    body: { pushTo: [], receiveFrom: [phone.deviceId, spare.deviceId] },
  });
  assert.deepEqual(tabletUpdated.canRemoteSendTo, [phone.deviceId]);

  // 5. Tablet can now send reverse targetDeviceId to Phone.
  const allowed = await api(tablet.deviceToken, "/api/v1/messages", {
    method: "POST",
    body: {
      eventId: "reverse-allowed-0001",
      targetDeviceId: phone.deviceId,
      envelope: { algorithm: "test-only", ciphertext: "authorized-send-sms" },
    },
    expectedStatus: 202,
  });
  assert.deepEqual(allowed.acceptedTargets, [phone.deviceId]);

  // 6. Phone revokes allowRemoteSendFrom while keeping pushTo -> reverse send immediately blocked again.
  const revoked = await api(phone.deviceToken, "/api/v1/sync-routes", {
    method: "PUT",
    body: { pushTo: [tablet.deviceId], receiveFrom: [], allowRemoteSendFrom: [] },
  });
  assert.deepEqual(revoked.allowRemoteSendFrom, []);
  assert.deepEqual((await api(tablet.deviceToken, "/api/v1/devices")).canRemoteSendTo, []);
  await api(tablet.deviceToken, "/api/v1/messages", {
    method: "POST",
    body: {
      eventId: "reverse-revoked-0001",
      targetDeviceId: phone.deviceId,
      envelope: { algorithm: "test-only", ciphertext: "should-be-blocked" },
    },
    expectedStatus: 403,
  });
});

test("web portal persists and unchecks allowRemoteSendFrom cleanly", async () => {
  const phone = await connect("route-owner", "correct-horse-battery-staple", "Portal Phone", "android-17");
  const tablet = await connect("route-owner", "correct-horse-battery-staple", "Portal Tablet", "android-16");

  const loginRes = await fetch(`${baseUrl}/login`, {
    method: "POST",
    redirect: "manual",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ username: "route-owner", password: "correct-horse-battery-staple" }),
  });
  assert.equal(loginRes.status, 302);
  const cookie = loginRes.headers.get("set-cookie").split(";")[0];
  const portalHtml = await (await fetch(`${baseUrl}/portal`, { headers: { cookie } })).text();
  const csrf = /name="csrf" value="([^"]+)"/.exec(portalHtml)[1];

  const enableRes = await fetch(`${baseUrl}/portal/routes`, {
    method: "POST",
    redirect: "manual",
    headers: { cookie, "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      csrf,
      deviceId: phone.deviceId,
      pushTo: tablet.deviceId,
      allowRemoteSendFrom: tablet.deviceId,
    }),
  });
  assert.equal(enableRes.status, 302);
  assert.deepEqual((await api(phone.deviceToken, "/api/v1/devices")).allowRemoteSendFrom, [tablet.deviceId]);
  assert.deepEqual((await api(tablet.deviceToken, "/api/v1/devices")).canRemoteSendTo, [phone.deviceId]);

  const afterEnableHtml = await (await fetch(`${baseUrl}/portal`, { headers: { cookie } })).text();
  assert.match(afterEnableHtml, new RegExp(`name="allowRemoteSendFrom" value="${tablet.deviceId}" checked>`));

  // Unchecking allowRemoteSendFrom removes permission.
  const disableRes = await fetch(`${baseUrl}/portal/routes`, {
    method: "POST",
    redirect: "manual",
    headers: { cookie, "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      csrf,
      deviceId: phone.deviceId,
      pushTo: tablet.deviceId,
    }),
  });
  assert.equal(disableRes.status, 302);
  assert.deepEqual((await api(phone.deviceToken, "/api/v1/devices")).allowRemoteSendFrom, []);
  assert.deepEqual((await api(tablet.deviceToken, "/api/v1/devices")).canRemoteSendTo, []);
});

async function connect(username, password, deviceName, platform) {
  const response = await fetch(`${baseUrl}/api/v1/connect`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ username, password, deviceName, platform, publicKey: `${deviceName}-pk` }),
  });
  assert.equal(response.status, 201);
  return response.json();
}

async function api(token, path, options = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    method: options.method ?? "GET",
    headers: {
      authorization: `Bearer ${token}`,
      ...(options.body ? { "content-type": "application/json" } : {}),
    },
    body: options.body ? JSON.stringify(options.body) : undefined,
  });
  const expectedStatus = options.expectedStatus ?? 200;
  if (response.status !== expectedStatus) {
    assert.fail(`Expected ${expectedStatus}, received ${response.status}: ${await response.text()}`);
  }
  return response.status === 204 ? null : response.json();
}
