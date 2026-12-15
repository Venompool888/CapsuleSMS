import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "node:test";
import { createApp } from "../src/app.js";
import {
  ACK_DEDUPE_RETENTION_MS,
  cleanExpired,
  createUser,
  openDatabase,
} from "../src/db.js";

test("openDatabase sets PRAGMA synchronous=NORMAL, WAL mode, and creates all required indexes", () => {
  const dir = mkdtempSync(join(tmpdir(), "capsule-db-"));
  const dbPath = join(dir, "sync.sqlite");
  const db = openDatabase(dbPath);
  try {
    assert.equal(db.prepare("PRAGMA foreign_keys").get().foreign_keys, 1);
    assert.equal(db.prepare("PRAGMA synchronous").get().synchronous, 1); // 1 = NORMAL
    assert.equal(db.prepare("PRAGMA journal_mode").get().journal_mode.toLowerCase(), "wal");

    const indexNames = (table) => new Set(db.prepare(`PRAGMA index_list(${table})`).all().map((row) => row.name));
    assert.ok(indexNames("sessions").has("sessions_expires_at"));
    assert.ok(indexNames("enrollments").has("enrollments_expires_at"));
    assert.ok(indexNames("message_deliveries").has("message_deliveries_expires_at"));
    assert.ok(indexNames("message_deliveries").has("message_deliveries_acknowledged_at"));
    assert.ok(indexNames("message_deliveries").has("message_target_cursor"));
    assert.ok(indexNames("devices").has("devices_user_id"));

    // Explicit checkpoint option succeeds cleanly on WAL database.
    cleanExpired(db, { checkpoint: true });
  } finally {
    db.close();
    rmSync(dir, { recursive: true, force: true });
  }
});

test("devices.last_seen_at writes are throttled to once per 60s", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "seen-user", password: "correct-horse-battery-staple" });
  const app = createApp({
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
  const server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  try {
    const dev = await (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "seen-user", password: "correct-horse-battery-staple", deviceName: "Throttle Phone" }),
    })).json();

    // First authenticated request sets last_seen_at from null.
    await fetch(`${baseUrl}/api/v1/devices`, { headers: { authorization: `Bearer ${dev.deviceToken}` } });
    const firstSeen = db.prepare("SELECT last_seen_at FROM devices WHERE id = ?").get(dev.deviceId).last_seen_at;
    assert.ok(firstSeen > 0);

    // Backdate last_seen_at by 10 seconds (< 60s throttle window): next request must NOT write.
    const recentSeen = Date.now() - 10_000;
    db.prepare("UPDATE devices SET last_seen_at = ? WHERE id = ?").run(recentSeen, dev.deviceId);
    await fetch(`${baseUrl}/api/v1/devices`, { headers: { authorization: `Bearer ${dev.deviceToken}` } });
    assert.equal(
      db.prepare("SELECT last_seen_at FROM devices WHERE id = ?").get(dev.deviceId).last_seen_at,
      recentSeen,
    );

    // Backdate last_seen_at by 61 seconds (> 60s throttle window): next request MUST write.
    const staleSeen = Date.now() - 61_000;
    db.prepare("UPDATE devices SET last_seen_at = ? WHERE id = ?").run(staleSeen, dev.deviceId);
    await fetch(`${baseUrl}/api/v1/devices`, { headers: { authorization: `Bearer ${dev.deviceToken}` } });
    const updatedSeen = db.prepare("SELECT last_seen_at FROM devices WHERE id = ?").get(dev.deviceId).last_seen_at;
    assert.ok(updatedSeen > staleSeen + 50_000);
  } finally {
    app.closeWaiters();
    server.closeIdleConnections();
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});

test("acked message_deliveries retain dedupe tombstones for >= 35 min to block replay", async () => {
  assert.ok(ACK_DEDUPE_RETENTION_MS >= 35 * 60 * 1000, "Retention window must cover >= 35 min");

  const db = openDatabase(":memory:");
  await createUser(db, { username: "replay-user", password: "correct-horse-battery-staple" });
  const app = createApp({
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
  const server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  try {
    const connect = async (deviceName) => (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "replay-user", password: "correct-horse-battery-staple", deviceName }),
    })).json();
    const sender = await connect("Sender");
    const receiver = await connect("Receiver");

    await fetch(`${baseUrl}/api/v1/sync-routes`, {
      method: "PUT",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ pushTo: [receiver.deviceId], receiveFrom: [] }),
    });

    const eventId = `${sender.deviceId}:replay-test-0001`;
    await fetch(`${baseUrl}/api/v1/messages`, {
      method: "POST",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ eventId, envelope: { ciphertext: "secret" } }),
    });

    const inbox = await (await fetch(`${baseUrl}/api/v1/messages`, {
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    })).json();
    assert.equal(inbox.messages.length, 1);

    const ackRes = await fetch(`${baseUrl}/api/v1/messages/${inbox.messages[0].deliveryId}/ack`, {
      method: "POST",
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    });
    assert.equal(ackRes.status, 204);

    // Verify ciphertext is immediately cleared to 'null' while tombstone row stays.
    const row = db.prepare("SELECT envelope, acknowledged_at FROM message_deliveries WHERE event_id = ?").get(eventId);
    assert.equal(row.envelope, "null");
    assert.ok(row.acknowledged_at > 0);

    // Cleanup 34m59s after ack MUST retain the tombstone so replay is blocked by UNIQUE(event_id, target_device_id).
    cleanExpired(db, { now: row.acknowledged_at + 35 * 60 * 1000 - 1_000 });
    assert.ok(db.prepare("SELECT 1 FROM message_deliveries WHERE event_id = ?").get(eventId));

    // Replaying the same eventId must NOT re-deliver to receiver!
    await fetch(`${baseUrl}/api/v1/messages`, {
      method: "POST",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ eventId, envelope: { ciphertext: "replayed-secret" } }),
    });
    const afterReplay = await (await fetch(`${baseUrl}/api/v1/messages`, {
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    })).json();
    assert.equal(afterReplay.messages.length, 0);

    // Cleanup AFTER the retention window removes the tombstone cleanly.
    cleanExpired(db, { now: row.acknowledged_at + ACK_DEDUPE_RETENTION_MS + 1_000 });
    assert.equal(db.prepare("SELECT 1 FROM message_deliveries WHERE event_id = ?").get(eventId), undefined);
  } finally {
    app.closeWaiters();
    server.closeIdleConnections();
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});

test("/healthz checks SQLite with SELECT 1 and returns 503 when database is unavailable", async () => {
  const db = openDatabase(":memory:");
  const app = createApp({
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
  const server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  try {
    const okRes = await fetch(`${baseUrl}/healthz`);
    assert.equal(okRes.status, 200);
    const okBody = await okRes.json();
    assert.equal(okBody.status, "ok");
    assert.equal(okBody.db, "ok");

    db.close();

    const failRes = await fetch(`${baseUrl}/healthz`);
    assert.equal(failRes.status, 503);
    const failBody = await failRes.json();
    assert.equal(failBody.status, "error");
    assert.equal(failBody.db, "unavailable");
  } finally {
    app.closeWaiters();
    server.closeIdleConnections();
    await new Promise((resolve) => server.close(resolve));
  }
});

test("Docker, Caddyfile, and GitHub Actions server CI workflow are properly hardened", () => {
  const dockerfile = readFileSync(fileURLToPath(new URL("../Dockerfile", import.meta.url)), "utf8");
  const compose = readFileSync(fileURLToPath(new URL("../docker-compose.yml", import.meta.url)), "utf8");
  const caddyfile = readFileSync(fileURLToPath(new URL("../Caddyfile", import.meta.url)), "utf8");
  const workflow = readFileSync(fileURLToPath(new URL("../../.github/workflows/server.yml", import.meta.url)), "utf8");

  assert.doesNotMatch(dockerfile, /FROM node:22-bookworm-slim/);
  assert.match(dockerfile, /FROM node:22\.14-bookworm-slim AS dependencies/);
  assert.match(dockerfile, /FROM node:22\.14-bookworm-slim\r?\n/);

  assert.match(compose, /healthcheck:/);
  assert.match(compose, /\/healthz/);

  assert.match(caddyfile, /Strict-Transport-Security/);

  assert.match(workflow, /working-directory:\s*server/);
  assert.match(workflow, /npm test/);
});

test("cleanExpired runs on background timer instead of request hot-path", async () => {
  const db = openDatabase(":memory:");
  const userId = await createUser(db, { username: "bg-clean-user", password: "correct-horse-battery-staple" });
  const past = Date.now() - 10_000;
  db.prepare(`
    INSERT INTO sessions (token_hash, user_id, csrf_token, expires_at, created_at)
    VALUES ('expired-token-hash', ?, 'csrf', ?, ?)
  `).run(userId, past, past - 10_000);

  // With cleanupIntervalMs = 0 (disabled), requests must NOT perform hot-path cleanup.
  const appNoBg = createApp({
    db,
    config: {
      publicBaseUrl: "http://127.0.0.1",
      sessionTtlMs: 60_000,
      messageTtlMs: 60_000,
      allowInsecureHttp: true,
      trustProxy: false,
      cleanupIntervalMs: 0,
    },
  });
  const serverNoBg = appNoBg.listen(0, "127.0.0.1");
  await new Promise((resolve) => serverNoBg.once("listening", resolve));
  try {
    const res = await fetch(`http://127.0.0.1:${serverNoBg.address().port}/healthz`);
    assert.equal(res.status, 200);
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM sessions").get().count, 1);
  } finally {
    appNoBg.closeWaiters();
    serverNoBg.closeIdleConnections();
    await new Promise((resolve) => serverNoBg.close(resolve));
  }

  // With a short background interval, the timer cleans up expired rows automatically.
  const appBg = createApp({
    db,
    config: {
      publicBaseUrl: "http://127.0.0.1",
      sessionTtlMs: 60_000,
      messageTtlMs: 60_000,
      allowInsecureHttp: true,
      trustProxy: false,
      cleanupIntervalMs: 30,
    },
  });
  try {
    await new Promise((resolve) => setTimeout(resolve, 100));
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM sessions").get().count, 0);
  } finally {
    appBg.closeWaiters();
    db.close();
  }
});

test("POST /api/v1/messages atomically enforces pending cap across multiple targets", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "multi-target-user", password: "correct-horse-battery-staple" });
  const app = createApp({
    db,
    config: {
      publicBaseUrl: "http://127.0.0.1",
      sessionTtlMs: 60_000,
      messageTtlMs: 60_000,
      allowInsecureHttp: true,
      trustProxy: false,
      cleanupIntervalMs: 0,
      maxPendingPerTarget: 1,
    },
  });
  const server = app.listen(0, "127.0.0.1");
  await new Promise((resolve) => server.once("listening", resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  try {
    const connect = async (deviceName) => (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "multi-target-user", password: "correct-horse-battery-staple", deviceName }),
    })).json();
    const sender = await connect("Sender");
    const targetA = await connect("Target A");
    const targetB = await connect("Target B");

    await fetch(`${baseUrl}/api/v1/sync-routes`, {
      method: "PUT",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ pushTo: [targetA.deviceId, targetB.deviceId], receiveFrom: [] }),
    });

    // Fill Target B to cap=1 via targeted send.
    const fillB = await fetch(`${baseUrl}/api/v1/messages`, {
      method: "POST",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ eventId: "fill-b-0001", targetDeviceId: targetB.deviceId, envelope: { c: 1 } }),
    });
    assert.equal(fillB.status, 202);
    assert.deepEqual((await fillB.json()).acceptedTargets, [targetB.deviceId]);

    // Multi-target fan-out accepts Target A and skips capped Target B atomically.
    const fanout = await fetch(`${baseUrl}/api/v1/messages`, {
      method: "POST",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ eventId: "fanout-0002", envelope: { c: 2 } }),
    });
    assert.equal(fanout.status, 202);
    assert.deepEqual((await fanout.json()).acceptedTargets, [targetA.deviceId]);
  } finally {
    app.closeWaiters();
    server.closeIdleConnections();
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});
