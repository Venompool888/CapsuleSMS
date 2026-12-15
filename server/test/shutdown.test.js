import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "node:test";
import { createApp } from "../src/app.js";
import { createUser, openDatabase } from "../src/db.js";

const serverEntry = fileURLToPath(new URL("../src/server.js", import.meta.url));

test("closeWaiters immediately wakes active /messages/wait clients with 503 + Connection: close", async () => {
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
    await createUser(db, { username: "shutdown-user", password: "correct-horse-battery-staple" });
    const connectRes = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        username: "shutdown-user",
        password: "correct-horse-battery-staple",
        deviceName: "Waiter Phone",
      }),
    });
    assert.equal(connectRes.status, 201);
    const { deviceToken } = await connectRes.json();

    const started = Date.now();
    const waitPromise = fetch(`${baseUrl}/api/v1/messages/wait?timeout=30`, {
      headers: { authorization: `Bearer ${deviceToken}` },
    });
    await new Promise((resolve) => setTimeout(resolve, 60));

    const closedCount = app.closeWaiters();
    assert.equal(closedCount, 1);

    const waitRes = await waitPromise;
    assert.ok(Date.now() - started < 2_000, "waiter should close promptly instead of waiting 30s");
    assert.equal(waitRes.status, 503);
    assert.equal(waitRes.headers.get("connection")?.toLowerCase(), "close");
    assert.equal((await waitRes.json()).error, "server_shutting_down");

    // Any new wait request arriving during shutdown must also fail fast with 503 + Connection: close.
    const lateRes = await fetch(`${baseUrl}/api/v1/messages/wait?timeout=30`, {
      headers: { authorization: `Bearer ${deviceToken}` },
    });
    assert.equal(lateRes.status, 503);
    assert.equal(lateRes.headers.get("connection")?.toLowerCase(), "close");
    assert.equal((await lateRes.json()).error, "server_shutting_down");
  } finally {
    server.closeIdleConnections();
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});

test("SIGTERM gracefully shuts down server.js with an open 30s /wait well before TimeoutStopSec=20s", async () => {
  const dir = mkdtempSync(join(tmpdir(), "capsule-shutdown-"));
  const dbPath = join(dir, "sync.sqlite");
  const child = spawn(process.execPath, [serverEntry], {
    env: {
      ...process.env,
      HOST: "127.0.0.1",
      PORT: "0",
      DATABASE_PATH: dbPath,
      PUBLIC_BASE_URL: "http://127.0.0.1:8787",
      ADMIN_USERNAME: "admin",
      ADMIN_PASSWORD: "super-secret-admin-password",
      ALLOW_INSECURE_HTTP: "1",
      TRUST_PROXY: "0",
    },
    stdio: ["ignore", "pipe", "pipe"],
  });

  let stdout = "";
  let stderr = "";
  let port = null;
  const listening = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`Server failed to start. stdout=${stdout} stderr=${stderr}`)), 10_000);
    child.stdout.on("data", (chunk) => {
      stdout += chunk.toString("utf8");
      const match = /listening on 127\.0\.0\.1:(\d+)/.exec(stdout);
      if (match) {
        port = Number(match[1]);
        clearTimeout(timer);
        resolve();
      }
    });
    child.stderr.on("data", (chunk) => { stderr += chunk.toString("utf8"); });
    child.once("exit", (code, signal) => {
      clearTimeout(timer);
      if (port == null) reject(new Error(`Exited early code=${code} signal=${signal} stderr=${stderr}`));
    });
  });

  try {
    await listening;
    const baseUrl = `http://127.0.0.1:${port}`;
    const connectRes = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        username: "admin",
        password: "super-secret-admin-password",
        deviceName: "Live Waiter",
      }),
    });
    assert.equal(connectRes.status, 201);
    const { deviceToken } = await connectRes.json();

    const waitPromise = fetch(`${baseUrl}/api/v1/messages/wait?timeout=30`, {
      headers: { authorization: `Bearer ${deviceToken}` },
    });
    await new Promise((resolve) => setTimeout(resolve, 100));

    const sigtermAt = Date.now();
    const exitPromise = new Promise((resolve) => {
      child.once("exit", (code, signal) => resolve({ code, signal }));
    });
    child.kill("SIGTERM");

    const waitRes = await waitPromise;
    assert.equal(waitRes.status, 503);
    assert.equal(waitRes.headers.get("connection")?.toLowerCase(), "close");
    assert.equal((await waitRes.json()).error, "server_shutting_down");

    const { code, signal } = await exitPromise;
    const elapsedMs = Date.now() - sigtermAt;
    assert.equal(signal, null);
    assert.equal(code, 0);
    assert.ok(elapsedMs < 4_000, `Expected clean shutdown < 4s, took ${elapsedMs}ms`);

    // Verify SQLite DB closed cleanly and remains readable.
    const reopened = openDatabase(dbPath);
    try {
      const devices = reopened.prepare("SELECT name FROM devices").all();
      assert.equal(devices.length, 1);
      assert.equal(devices[0].name, "Live Waiter");
    } finally {
      reopened.close();
    }
  } finally {
    if (child.exitCode === null && child.signalCode === null) child.kill("SIGKILL");
    rmSync(dir, { recursive: true, force: true });
  }
});
