import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { test } from "node:test";
import { createApp, createBoundedRateTracker, parseCookies } from "../src/app.js";
import { createEnrollment, createUser, ensureAdmin, openDatabase } from "../src/db.js";
import { safeEqualText } from "../src/security.js";

function startApp(db, overrides = {}) {
  const app = createApp({
    db,
    config: {
      publicBaseUrl: "http://127.0.0.1",
      sessionTtlMs: 60 * 60 * 1000,
      messageTtlMs: 24 * 60 * 60 * 1000,
      allowInsecureHttp: true,
      trustProxy: false,
      cleanupIntervalMs: 0,
      ...overrides,
    },
  });
  const server = app.listen(0, "127.0.0.1");
  return new Promise((resolve) => {
    server.once("listening", () => {
      resolve({
        app,
        server,
        baseUrl: `http://127.0.0.1:${server.address().port}`,
        close: async () => {
          app.closeWaiters();
          server.closeIdleConnections();
          await new Promise((done) => server.close(done));
        },
      });
    });
  });
}

test("parseCookies safely handles malformed percent encoding, missing '=', and prototype keys", () => {
  const parsed = parseCookies("a=1; broken=%E0%A4%A; %bad=x; noequals; =emptyname; __proto__=evil; constructor=evil; ok=hello%20world");
  assert.equal(Object.getPrototypeOf(parsed), null);
  assert.equal(parsed.a, "1");
  assert.equal(parsed.ok, "hello world");
  assert.equal("broken" in parsed, false);
  assert.equal("noequals" in parsed, false);
  assert.equal("__proto__" in parsed, false);
  assert.equal("constructor" in parsed, false);
});

test("malformed Cookie '%' does not crash routes or double-fault inside error middleware", async () => {
  const db = openDatabase(":memory:");
  const { baseUrl, close } = await startApp(db);
  try {
    const rootRes = await fetch(`${baseUrl}/`, {
      redirect: "manual",
      headers: { cookie: "capsule_session=%" },
    });
    assert.equal(rootRes.status, 302);
    assert.equal(rootRes.headers.get("location"), "/login");

    // Force an error on a web route while sending a malformed Cookie header.
    const errRes = await fetch(`${baseUrl}/login`, {
      method: "POST",
      headers: {
        cookie: "capsule_session=%E0%A4%A; malformed",
        "content-type": "application/x-www-form-urlencoded",
      },
      body: "a=".padEnd(40 * 1024, "x"), // exceeds 32kb urlencoded limit -> triggers error middleware
    });
    assert.equal(errRes.status, 413);
    const html = await errRes.text();
    assert.doesNotMatch(html, /URIError|at decodeURIComponent/);
  } finally {
    await close();
    db.close();
  }
});

test("safeEqualText rejects non-strings and unequal inputs cleanly", () => {
  assert.equal(safeEqualText("secret-token", "secret-token"), true);
  assert.equal(safeEqualText("secret-token", "secret-tokeN"), false);
  assert.equal(safeEqualText("short", "longer"), false);
  assert.equal(safeEqualText(undefined, undefined), false);
  assert.equal(safeEqualText(undefined, null), false);
  assert.equal(safeEqualText(null, ""), false);
  assert.equal(safeEqualText(123, "123"), false);
});

test("createBoundedRateTracker caps map size and prunes expired entries", () => {
  const tracker = createBoundedRateTracker({ windowMs: 1_000, maxAttempts: 2, maxEntries: 5 });
  for (let i = 0; i < 30; i++) {
    const check = tracker.inspect(`ip-${i}`, 10_000 + i);
    assert.equal(check.allowed, true);
    tracker.record(`ip-${i}`, check.recent, 10_000 + i);
    assert.ok(tracker.size <= 5, `map size ${tracker.size} exceeded cap 5`);
  }
  // After window expires, inspection prunes stale entries.
  const later = tracker.inspect("fresh-ip", 20_000);
  assert.equal(later.allowed, true);
  assert.equal(tracker.size, 0);
});

test("loginLimiter enforces per-username limit across IPs and returns HTML 429 on POST /login", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "rate-target", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db, {
    trustProxy: true,
    loginRateLimitMax: 10,
    loginUserRateLimitMax: 2,
    loginRateLimitWindowMs: 60_000,
  });
  try {
    for (let i = 1; i <= 2; i++) {
      const res = await fetch(`${baseUrl}/login`, {
        method: "POST",
        headers: {
          "content-type": "application/x-www-form-urlencoded",
          "x-forwarded-for": `198.51.100.${i}`,
        },
        body: new URLSearchParams({ username: "rate-target", password: "wrong-password-123" }),
      });
      assert.equal(res.status, 401);
    }
    // 3rd attempt from a brand-new IP against the same username must hit per-username HTML 429.
    const blocked = await fetch(`${baseUrl}/login`, {
      method: "POST",
      headers: {
        "content-type": "application/x-www-form-urlencoded",
        "x-forwarded-for": "198.51.100.99",
      },
      body: new URLSearchParams({ username: "rate-target", password: "wrong-password-123" }),
    });
    assert.equal(blocked.status, 429);
    assert.ok(Number(blocked.headers.get("retry-after")) >= 1);
    assert.match(blocked.headers.get("content-type"), /text\/html/);
    const body = await blocked.text();
    assert.match(body, /尝试次数过多/);
    assert.match(body, /<!doctype html>/i);
  } finally {
    await close();
    db.close();
  }
});

test("HTTPS is enforced on Bearer /api/v1/* routes when allowInsecureHttp=false and HSTS is set on HTTPS", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "https-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db, {
    allowInsecureHttp: false,
    trustProxy: true,
  });
  try {
    // Connect via trusted proxy HTTPS succeeds and returns HSTS header.
    const connectRes = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-forwarded-proto": "https",
      },
      body: JSON.stringify({
        username: "https-user",
        password: "correct-horse-battery-staple",
        deviceName: "TLS Phone",
      }),
    });
    assert.equal(connectRes.status, 201);
    assert.match(connectRes.headers.get("strict-transport-security") ?? "", /max-age=31536000/);
    const { deviceToken } = await connectRes.json();

    // Plain HTTP Bearer calls MUST be rejected with 426 and MUST NOT set HSTS.
    for (const [method, path, body] of [
      ["GET", "/api/v1/devices", undefined],
      ["GET", "/api/v1/messages", undefined],
      ["GET", "/api/v1/messages/wait?timeout=1", undefined],
      ["POST", "/api/v1/messages", { eventId: "https-check-0001", envelope: { a: 1 } }],
    ]) {
      const httpRes = await fetch(`${baseUrl}${path}`, {
        method,
        headers: {
          authorization: `Bearer ${deviceToken}`,
          ...(body ? { "content-type": "application/json" } : {}),
        },
        body: body ? JSON.stringify(body) : undefined,
      });
      assert.equal(httpRes.status, 426, `${method} ${path} should require HTTPS`);
      assert.equal(httpRes.headers.get("strict-transport-security"), null);
    }

    // HTTPS Bearer call succeeds and includes HSTS.
    const httpsRes = await fetch(`${baseUrl}/api/v1/devices`, {
      headers: {
        authorization: `Bearer ${deviceToken}`,
        "x-forwarded-proto": "https",
      },
    });
    assert.equal(httpsRes.status, 200);
    assert.match(httpsRes.headers.get("strict-transport-security") ?? "", /max-age=31536000/);
  } finally {
    await close();
    db.close();
  }
});

test("enrollment validates device inputs, user.enabled, and device cap BEFORE burning the one-time code", async () => {
  const db = openDatabase(":memory:");
  const userId = await createUser(db, { username: "enroll-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db, { maxDevicesPerUser: 1 });
  try {
    const enrollment = createEnrollment(db, { userId, createdBy: userId });

    // 1. Invalid deviceName -> 400, code NOT burned.
    const badName = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ enrollmentCode: enrollment.code, deviceName: "   ", platform: "android" }),
    });
    assert.equal(badName.status, 400);

    // 2. Invalid platform -> 400, code NOT burned.
    const badPlatform = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ enrollmentCode: enrollment.code, deviceName: "Valid Phone", platform: "invalid platform!" }),
    });
    assert.equal(badPlatform.status, 400);

    // 3. Oversized publicKey -> 400, code NOT burned.
    const badKey = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ enrollmentCode: enrollment.code, deviceName: "Valid Phone", publicKey: "k".repeat(5000) }),
    });
    assert.equal(badKey.status, 400);

    // 4. Disabled user -> 403 account_disabled, code NOT burned.
    db.prepare("UPDATE users SET enabled = 0 WHERE id = ?").run(userId);
    const disabledRes = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ enrollmentCode: enrollment.code, deviceName: "Valid Phone", platform: "android" }),
    });
    assert.equal(disabledRes.status, 403);
    assert.equal((await disabledRes.json()).error, "account_disabled");
    db.prepare("UPDATE users SET enabled = 1 WHERE id = ?").run(userId);

    // Verify code is still unused in DB and succeeds now!
    const stillUnused = db.prepare("SELECT used_at FROM enrollments WHERE id = ?").get(enrollment.id);
    assert.equal(stillUnused.used_at, null);

    const okRes = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ enrollmentCode: enrollment.code, deviceName: "Valid Phone", platform: "android" }),
    });
    assert.equal(okRes.status, 201);

    // 5. Device cap reached (maxDevicesPerUser = 1) -> 409, second enrollment code is NOT burned.
    const secondEnrollment = createEnrollment(db, { userId, createdBy: userId });
    const cappedRes = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ enrollmentCode: secondEnrollment.code, deviceName: "Second Phone", platform: "android" }),
    });
    assert.equal(cappedRes.status, 409);
    assert.equal((await cappedRes.json()).error, "device_limit_reached");
    assert.equal(
      db.prepare("SELECT used_at FROM enrollments WHERE id = ?").get(secondEnrollment.id).used_at,
      null,
    );
  } finally {
    await close();
    db.close();
  }
});

test("concurrent /messages/wait evicts older waiter cleanly and device revoke / user disable close waiters immediately", async () => {
  const db = openDatabase(":memory:");
  await ensureAdmin(db, "admin", "super-secret-admin-password");
  const userId = await createUser(db, { username: "waiter-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db);
  try {
    const connectDev = async (name) => {
      const res = await fetch(`${baseUrl}/api/v1/connect`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          username: "waiter-user",
          password: "correct-horse-battery-staple",
          deviceName: name,
        }),
      });
      assert.equal(res.status, 201);
      return res.json();
    };
    const sender = await connectDev("Sender");
    const receiver = await connectDev("Receiver");
    const receiver2 = await connectDev("Receiver 2");

    await fetch(`${baseUrl}/api/v1/sync-routes`, {
      method: "PUT",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ pushTo: [receiver.deviceId, receiver2.deviceId], receiveFrom: [] }),
    });

    // 1. Reconnecting /messages/wait evicts the older waiter with 409 + Connection: close.
    const wait1 = fetch(`${baseUrl}/api/v1/messages/wait?timeout=25`, {
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    });
    await new Promise((resolve) => setTimeout(resolve, 60));
    const wait2 = fetch(`${baseUrl}/api/v1/messages/wait?timeout=25`, {
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    });
    const wait1Res = await wait1;
    assert.equal(wait1Res.status, 409);
    assert.equal(wait1Res.headers.get("connection")?.toLowerCase(), "close");
    assert.equal((await wait1Res.json()).error, "waiter_replaced");

    // Verify wait2 is still registered and wakes when a message arrives (wait1's close did not remove wait2).
    await new Promise((resolve) => setTimeout(resolve, 60));
    const postRes = await fetch(`${baseUrl}/api/v1/messages`, {
      method: "POST",
      headers: { authorization: `Bearer ${sender.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({ eventId: "wait-evict-check-0001", envelope: { ciphertext: "hi" } }),
    });
    assert.equal(postRes.status, 202);
    const wait2Res = await wait2;
    assert.equal(wait2Res.status, 200);
    assert.equal((await wait2Res.json()).available, true);

    // Ack so receiver can park on /wait again.
    const inbox = await (await fetch(`${baseUrl}/api/v1/messages`, {
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    })).json();
    await fetch(`${baseUrl}/api/v1/messages/${inbox.messages[0].deliveryId}/ack`, {
      method: "POST",
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    });

    // 2. Revoking device via portal immediately terminates active waiter with 401.
    const waitRevoke = fetch(`${baseUrl}/api/v1/messages/wait?timeout=25`, {
      headers: { authorization: `Bearer ${receiver.deviceToken}` },
    });
    await new Promise((resolve) => setTimeout(resolve, 60));
    const userLogin = await fetch(`${baseUrl}/login`, {
      method: "POST",
      redirect: "manual",
      headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ username: "waiter-user", password: "correct-horse-battery-staple" }),
    });
    const userCookie = userLogin.headers.get("set-cookie").split(";")[0];
    const userPortal = await (await fetch(`${baseUrl}/portal`, { headers: { cookie: userCookie } })).text();
    const userCsrf = /name="csrf" value="([^"]+)"/.exec(userPortal)[1];

    const revokeStarted = Date.now();
    const revokeRes = await fetch(`${baseUrl}/portal/devices/${receiver.deviceId}/revoke`, {
      method: "POST",
      redirect: "manual",
      headers: { cookie: userCookie, "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ csrf: userCsrf }),
    });
    assert.equal(revokeRes.status, 302);
    const waitRevokeRes = await waitRevoke;
    assert.ok(Date.now() - revokeStarted < 2_000);
    assert.equal(waitRevokeRes.status, 401);
    assert.equal((await waitRevokeRes.json()).error, "device_revoked");

    // 3. Disabling user via admin immediately terminates active waiters for that user's devices.
    // Ack receiver2's pending message first.
    const inbox2 = await (await fetch(`${baseUrl}/api/v1/messages`, {
      headers: { authorization: `Bearer ${receiver2.deviceToken}` },
    })).json();
    await fetch(`${baseUrl}/api/v1/messages/${inbox2.messages[0].deliveryId}/ack`, {
      method: "POST",
      headers: { authorization: `Bearer ${receiver2.deviceToken}` },
    });

    const waitDisable = fetch(`${baseUrl}/api/v1/messages/wait?timeout=25`, {
      headers: { authorization: `Bearer ${receiver2.deviceToken}` },
    });
    await new Promise((resolve) => setTimeout(resolve, 60));

    const adminLogin = await fetch(`${baseUrl}/login`, {
      method: "POST",
      redirect: "manual",
      headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ username: "admin", password: "super-secret-admin-password" }),
    });
    const adminCookie = adminLogin.headers.get("set-cookie").split(";")[0];
    const adminHtml = await (await fetch(`${baseUrl}/admin`, { headers: { cookie: adminCookie } })).text();
    const adminCsrf = /name="csrf" value="([^"]+)"/.exec(adminHtml)[1];

    const disableStarted = Date.now();
    const toggleRes = await fetch(`${baseUrl}/admin/users/${userId}/toggle`, {
      method: "POST",
      redirect: "manual",
      headers: { cookie: adminCookie, "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ csrf: adminCsrf }),
    });
    assert.equal(toggleRes.status, 302);
    const waitDisableRes = await waitDisable;
    assert.ok(Date.now() - disableStarted < 2_000);
    assert.equal(waitDisableRes.status, 401);
    assert.equal((await waitDisableRes.json()).error, "account_disabled");
  } finally {
    await close();
    db.close();
  }
});

test("per-device API rate limit isolates devices and returns 429 with Retry-After", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "api-limit-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db, {
    deviceRateLimitMax: 3,
    deviceRateLimitWindowMs: 60_000,
  });
  try {
    const devA = await (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "api-limit-user", password: "correct-horse-battery-staple", deviceName: "A" }),
    })).json();
    const devB = await (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "api-limit-user", password: "correct-horse-battery-staple", deviceName: "B" }),
    })).json();

    for (let i = 0; i < 3; i++) {
      const ok = await fetch(`${baseUrl}/api/v1/devices`, {
        headers: { authorization: `Bearer ${devA.deviceToken}` },
      });
      assert.equal(ok.status, 200);
    }
    const limited = await fetch(`${baseUrl}/api/v1/devices`, {
      headers: { authorization: `Bearer ${devA.deviceToken}` },
    });
    assert.equal(limited.status, 429);
    assert.ok(Number(limited.headers.get("retry-after")) >= 1);
    assert.equal((await limited.json()).error, "rate_limited");

    // Device B has its own quota and still succeeds.
    const bOk = await fetch(`${baseUrl}/api/v1/devices`, {
      headers: { authorization: `Bearer ${devB.deviceToken}` },
    });
    assert.equal(bOk.status, 200);
  } finally {
    await close();
    db.close();
  }
});

test("API error middleware does not leak raw internal error messages on unexpected 500s", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "err-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db);
  try {
    const dev = await (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "err-user", password: "correct-horse-battery-staple", deviceName: "Phone" }),
    })).json();

    // Corrupt a stored envelope string directly in SQLite so GET /api/v1/messages throws a raw SyntaxError.
    db.prepare(`
      INSERT INTO message_deliveries
      (event_id, source_device_id, target_device_id, envelope, created_at, expires_at)
      VALUES ('corrupt-row-0001', ?, ?, 'NOT_VALID_JSON_SECRET_SENTINEL', ?, ?)
    `).run(dev.deviceId, dev.deviceId, Date.now(), Date.now() + 60_000);

    const errRes = await fetch(`${baseUrl}/api/v1/messages`, {
      headers: { authorization: `Bearer ${dev.deviceToken}` },
    });
    assert.equal(errRes.status, 500);
    const body = await errRes.json();
    assert.equal(body.error, "internal_error");
    assert.doesNotMatch(body.message, /NOT_VALID_JSON_SECRET_SENTINEL|Unexpected token|JSON/);

    // Malformed client JSON still produces 400 without exposing raw parser internals.
    const badJsonRes = await fetch(`${baseUrl}/api/v1/messages`, {
      method: "POST",
      headers: { authorization: `Bearer ${dev.deviceToken}`, "content-type": "application/json" },
      body: "{bad json",
    });
    assert.equal(badJsonRes.status, 400);
    const badJsonBody = await badJsonRes.json();
    assert.doesNotMatch(badJsonBody.message, /Expected property name|position/);
  } finally {
    await close();
    db.close();
  }
});

test("deploy docs and socket unit contain no leaked private Tailnet hostnames or IPs", () => {
  const sgbatMd = readFileSync(fileURLToPath(new URL("../deploy/sgbat.md", import.meta.url)), "utf8");
  const tailnetSocket = readFileSync(
    fileURLToPath(new URL("../deploy/capsule-sms-sync-tailnet.socket", import.meta.url)),
    "utf8",
  );
  for (const content of [sgbatMd, tailnetSocket]) {
    // No concrete Tailscale tailnet IDs (e.g., host.tail12345.ts.net) or concrete CGNAT IPv4 addresses.
    assert.doesNotMatch(content, /\b[a-z0-9-]+\.tail[0-9a-f]{4,}\.ts\.net\b/i);
    assert.doesNotMatch(content, /\b100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d+\.\d+\b/);
    assert.doesNotMatch(content, /\/releases\/\d{8}T\d{6}Z/);
  }
  assert.match(sgbatMd, /your-host\.tailnet\.ts\.net/);
  assert.match(sgbatMd, /100\.x\.y\.z/);
  assert.match(tailnetSocket, /100\.x\.y\.z:8445/);
});

test("spoofed X-Forwarded-Proto and X-Forwarded-For headers are ignored when trustProxy=false", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "spoof-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db, {
    allowInsecureHttp: false,
    trustProxy: false,
    loginRateLimitMax: 2,
    loginUserRateLimitMax: 100,
  });
  try {
    // Spoofed X-Forwarded-Proto: https cannot bypass HTTPS enforcement when trustProxy=false.
    const spoofHttps = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-forwarded-proto": "https",
        "x-forwarded-for": "198.51.100.1",
      },
      body: JSON.stringify({
        username: "spoof-user",
        password: "correct-horse-battery-staple",
        deviceName: "Spoof",
      }),
    });
    assert.equal(spoofHttps.status, 426);

    // Spoofed X-Forwarded-For with different IPs still counts against real socket IP.
    const second = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json", "x-forwarded-for": "198.51.100.2" },
      body: JSON.stringify({ username: "other-user", password: "wrong", deviceName: "Spoof" }),
    });
    assert.equal(second.status, 426);

    const third = await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json", "x-forwarded-for": "198.51.100.3" },
      body: JSON.stringify({ username: "another-user", password: "wrong", deviceName: "Spoof" }),
    });
    assert.equal(third.status, 429);
  } finally {
    await close();
    db.close();
  }
});

test("self/revoke immediately terminates an active /messages/wait connection", async () => {
  const db = openDatabase(":memory:");
  await createUser(db, { username: "self-revoke-user", password: "correct-horse-battery-staple" });
  const { baseUrl, close } = await startApp(db);
  try {
    const dev = await (await fetch(`${baseUrl}/api/v1/connect`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        username: "self-revoke-user",
        password: "correct-horse-battery-staple",
        deviceName: "Self Revoker",
      }),
    })).json();

    const waitPromise = fetch(`${baseUrl}/api/v1/messages/wait?timeout=25`, {
      headers: { authorization: `Bearer ${dev.deviceToken}` },
    });
    await new Promise((resolve) => setTimeout(resolve, 60));

    const started = Date.now();
    const revokeRes = await fetch(`${baseUrl}/api/v1/devices/self/revoke`, {
      method: "POST",
      headers: { authorization: `Bearer ${dev.deviceToken}`, "content-type": "application/json" },
      body: JSON.stringify({}),
    });
    assert.equal(revokeRes.status, 200);

    const waitRes = await waitPromise;
    assert.ok(Date.now() - started < 2_000);
    assert.equal(waitRes.status, 401);
    assert.equal((await waitRes.json()).error, "device_revoked");
  } finally {
    await close();
    db.close();
  }
});
