import express from "express";
import QRCode from "qrcode";
import { fileURLToPath } from "node:url";
import {
  DEFAULT_MAX_DEVICES_PER_USER,
  RECEIVE_ONLY_PLATFORM,
  cleanExpired,
  createDevice,
  createEnrollment,
  createSession,
  createUser,
  enrollDevice,
  replaceRoutes,
} from "./db.js";
import {
  hashPassword,
  normalizeUsername,
  safeEqualText,
  tokenHash,
  userError,
  verifyPassword,
} from "./security.js";
import {
  adminPage,
  errorPage,
  enrollmentPage,
  loginPage,
  portalPage,
} from "./views.js";

const COOKIE_NAME = "capsule_session";
const MAX_ENVELOPE_BYTES = 64 * 1024;
const MAX_ACK_BATCH = 500;
const MAX_PENDING_PER_TARGET = 10_000;
const LAST_SEEN_THROTTLE_MS = 60_000;
const DEFAULT_CLEANUP_INTERVAL_MS = 5 * 60_000;
const DEFAULT_RATE_LIMIT_MAX_ENTRIES = 10_000;

export function createApp({ db, config }) {
  const app = express();
  // At most 1 active long-poll waiter per deviceId; reconnecting evicts the prior waiter cleanly.
  const messageWaiters = new Map();
  let shuttingDown = false;

  app.disable("x-powered-by");
  if (config.trustProxy) {
    // Trust only loopback / private proxy hops rather than arbitrary direct clients.
    app.set(
      "trust proxy",
      typeof config.trustProxy === "string" ? config.trustProxy : "loopback, linklocal, uniquelocal",
    );
  }
  app.use(securityHeaders);
  app.use(express.json({ limit: "96kb" }));
  app.use(express.urlencoded({ extended: false, limit: "32kb" }));
  app.use("/assets", express.static(fileURLToPath(new URL("../public", import.meta.url)), {
    immutable: true,
    maxAge: "1h",
  }));

  const maxPendingPerTarget = config.maxPendingPerTarget ?? MAX_PENDING_PER_TARGET;
  const maxDevicesPerUser = config.maxDevicesPerUser ?? DEFAULT_MAX_DEVICES_PER_USER;
  const lastSeenThrottleMs = config.lastSeenThrottleMs ?? LAST_SEEN_THROTTLE_MS;
  const cleanupIntervalMs = config.cleanupIntervalMs ?? DEFAULT_CLEANUP_INTERVAL_MS;

  let cleanupTimer = null;
  if (cleanupIntervalMs > 0) {
    cleanupTimer = setInterval(() => {
      if (shuttingDown) return;
      try {
        cleanExpired(db, { checkpoint: true });
      } catch (error) {
        if (!shuttingDown) console.error("Background cleanup failed:", error);
      }
    }, cleanupIntervalMs);
    cleanupTimer.unref();
  }

  function closeDeviceWaiter(deviceId, status, code, message) {
    const waiter = messageWaiters.get(deviceId);
    if (waiter) waiter.terminate(status, code, message);
  }

  function closeUserWaiters(userId, status, code, message) {
    for (const waiter of [...messageWaiters.values()]) {
      if (waiter.userId === userId) waiter.terminate(status, code, message);
    }
  }

  function closeWaiters() {
    shuttingDown = true;
    if (cleanupTimer) {
      clearInterval(cleanupTimer);
      cleanupTimer = null;
    }
    const active = [...messageWaiters.values()];
    for (const waiter of active) {
      waiter.terminate(503, "server_shutting_down", "服务器正在关闭，请稍后重试");
    }
    return active.length;
  }

  app.closeWaiters = closeWaiters;
  app.locals.closeWaiters = closeWaiters;

  const limiter = loginLimiter(config);
  const apiDeviceLimiter = deviceApiLimiter(config);

  app.get("/healthz", (_req, res) => {
    try {
      const row = db.prepare("SELECT 1 AS ok").get();
      if (row?.ok !== 1) throw new Error("unexpected health check result");
      res.json({ status: "ok", service: "capsule-sms-sync", db: "ok" });
    } catch (error) {
      console.error("Health check failed:", error);
      res.status(503).json({ status: "error", service: "capsule-sms-sync", db: "unavailable" });
    }
  });
  app.get("/", (req, res) => res.redirect(readWebUser(req, db) ? "/portal" : "/login"));
  app.get("/login", (_req, res) => res.send(loginPage()));
  app.post("/login", limiter, asyncHandler(async (req, res) => {
    requireSecureRequest(req, config);
    const user = await authenticateUser(db, req.body?.username, req.body?.password);
    if (!user) return res.status(401).send(loginPage("用户名或密码错误"));
    const session = createSession(db, user.id, config.sessionTtlMs);
    res.cookie(COOKIE_NAME, session.token, cookieOptions(req, config, session.expiresAt));
    res.redirect(user.role === "admin" ? "/admin" : "/portal");
  }));
  app.post("/logout", requireWebUser(db), requireCsrf, (req, res) => {
    const token = parseCookies(req.headers.cookie)[COOKIE_NAME];
    if (token) db.prepare("DELETE FROM sessions WHERE token_hash = ?").run(tokenHash(token));
    res.clearCookie(COOKIE_NAME, { path: "/" });
    res.redirect("/login");
  });

  app.get("/admin", requireWebUser(db, "admin"), (req, res) => {
    const users = db.prepare(`
      SELECT u.id, u.username, u.role, u.enabled, COUNT(d.id) AS device_count
      FROM users u LEFT JOIN devices d ON d.user_id = u.id
      GROUP BY u.id ORDER BY u.role, u.username
    `).all();
    res.send(adminPage(req.webUser, users, notice(req)));
  });
  app.post("/admin/users", requireWebUser(db, "admin"), requireCsrf, asyncHandler(async (req, res) => {
    await createUser(db, { username: req.body?.username, password: req.body?.password });
    res.redirect("/admin?notice=user-created");
  }));
  app.post("/admin/users/:id/toggle", requireWebUser(db, "admin"), requireCsrf, (req, res) => {
    const updated = db.prepare(`
      UPDATE users SET enabled = CASE enabled WHEN 1 THEN 0 ELSE 1 END
      WHERE id = ? AND role = 'user'
      RETURNING enabled
    `).get(req.params.id);
    if (updated && updated.enabled === 0) {
      db.prepare("DELETE FROM sessions WHERE user_id = ?").run(req.params.id);
      closeUserWaiters(req.params.id, 401, "account_disabled", "账号已停用");
    }
    res.redirect("/admin?notice=user-toggled");
  });
  app.post("/admin/users/:id/password", requireWebUser(db, "admin"), requireCsrf, asyncHandler(async (req, res) => {
    const passwordHash = await hashPassword(req.body?.password);
    const changed = db.prepare("UPDATE users SET password_hash = ? WHERE id = ? AND role = 'user'")
      .run(passwordHash, req.params.id);
    if (!changed.changes) throw userError("用户不存在", 404);
    db.prepare("DELETE FROM sessions WHERE user_id = ?").run(req.params.id);
    res.redirect("/admin?notice=password-reset");
  }));

  app.get("/portal", requireWebUser(db), (req, res) => {
    const devices = db.prepare(`
      SELECT id, name, platform, enabled, last_seen_at, created_at
      FROM devices WHERE user_id = ? ORDER BY created_at
    `).all(req.webUser.id);
    const routes = db.prepare(`
      SELECT r.source_device_id, r.target_device_id, r.allow_remote_send FROM sync_routes r
      JOIN devices d ON d.id = r.source_device_id WHERE d.user_id = ?
    `).all(req.webUser.id);
    res.send(portalPage(req.webUser, devices, routes, notice(req)));
  });
  app.post("/portal/enrollments", requireWebUser(db), requireCsrf, asyncHandler(async (req, res) => {
    const enrollment = createEnrollment(db, {
      userId: req.webUser.id,
      createdBy: req.webUser.id,
    });
    const uri = enrollmentUri(config.publicBaseUrl, enrollment.code);
    const qrSvg = await QRCode.toString(uri, { type: "svg", margin: 1, width: 280 });
    res.send(enrollmentPage(req.webUser, enrollment, qrSvg, config.publicBaseUrl));
  }));
  app.post("/portal/devices/:id/revoke", requireWebUser(db), requireCsrf, (req, res) => {
    if (revokeDevice(db, req.params.id, req.webUser.id)) {
      closeDeviceWaiter(req.params.id, 401, "device_revoked", "设备已撤销");
    }
    res.redirect("/portal?notice=device-revoked");
  });
  app.post("/portal/routes", requireWebUser(db), requireCsrf, (req, res) => {
    replaceRoutes(
      db,
      req.webUser.id,
      req.body?.deviceId,
      req.body?.pushTo,
      req.body?.receiveFrom,
      req.body?.allowRemoteSendFrom,
    );
    res.redirect("/portal?notice=routes-saved");
  });

  app.post("/api/v1/connect", limiter, asyncHandler(async (req, res) => {
    requireSecureRequest(req, config);
    const body = req.body ?? {};
    let user;
    let device;
    if (body.enrollmentCode) {
      const enrolled = enrollDevice(db, {
        code: body.enrollmentCode,
        name: body.deviceName,
        platform: body.platform ?? "android",
        publicKey: body.publicKey,
        maxDevicesPerUser,
      });
      if (enrolled.status === "invalid_enrollment") {
        return jsonError(res, 401, "invalid_enrollment", "注册码无效、已使用或已过期");
      }
      if (enrolled.status === "user_disabled") {
        return jsonError(res, 403, "account_disabled", "账号已停用");
      }
      user = enrolled.user;
      device = enrolled.device;
    } else {
      user = await authenticateUser(db, body.username, body.password);
      if (!user) return jsonError(res, 401, "invalid_credentials", "用户名或密码错误");
      device = createDevice(db, {
        userId: user.id,
        name: body.deviceName,
        platform: body.platform ?? "android",
        publicKey: body.publicKey,
        maxDevicesPerUser,
      });
    }
    res.status(201).json({
      deviceId: device.id,
      deviceToken: device.token,
      account: user.username,
      serverTime: Date.now(),
    });
  }));

  app.use("/api/v1", (req, _res, next) => {
    requireSecureRequest(req, config);
    next();
  });
  app.use("/api/v1", requireDevice(db, lastSeenThrottleMs));
  app.use("/api/v1", apiDeviceLimiter);
  app.get("/api/v1/me", (req, res) => res.json(deviceState(db, req.device)));
  app.get("/api/v1/devices", (req, res) => res.json(deviceState(db, req.device)));
  app.put("/api/v1/sync-routes", (req, res) => {
    const body = req.body ?? {};
    replaceRoutes(
      db,
      req.device.user_id,
      req.device.id,
      body.pushTo,
      body.receiveFrom,
      body.allowRemoteSendFrom,
    );
    res.json(deviceState(db, req.device));
  });
  // Lets a device that is disconnecting retire its own token and routes.
  app.post("/api/v1/devices/self/revoke", (req, res) => {
    if (revokeDevice(db, req.device.id, req.device.user_id)) {
      closeDeviceWaiter(req.device.id, 401, "device_revoked", "设备已撤销");
    }
    res.json({ revoked: true });
  });
  app.post("/api/v1/messages", (req, res) => {
    // FluidCapsule only displays SMS. Without this, a receive-only device could use the
    // reverse direction of a phone→FluidCapsule route to make the phone send or store SMS.
    if (req.device.platform === RECEIVE_ONLY_PLATFORM) {
      return jsonError(res, 403, "receive_only_device", "此设备只能接收短信");
    }
    const body = req.body ?? {};
    const eventId = String(body.eventId ?? "");
    if (!/^[A-Za-z0-9._:-]{8,128}$/.test(eventId)) {
      return jsonError(res, 400, "invalid_event_id", "eventId 格式无效");
    }
    const envelopeBody = body.envelope;
    const envelope = envelopeBody && typeof envelopeBody === "object" && !Array.isArray(envelopeBody)
      ? JSON.stringify(envelopeBody)
      : "";
    if (!envelope || Buffer.byteLength(envelope) > MAX_ENVELOPE_BYTES) {
      return jsonError(res, 413, "invalid_envelope", "加密信封为空或超过 64 KiB");
    }
    const requestedTarget = String(body.targetDeviceId ?? "").trim();
    const routedTargets = requestedTarget
      ? db.prepare(`
          SELECT d.id FROM devices d
          WHERE d.id = ? AND d.user_id = ? AND d.enabled = 1 AND d.id != ?
            AND EXISTS (
              SELECT 1 FROM sync_routes r
              WHERE (r.source_device_id = ? AND r.target_device_id = d.id)
                 OR (r.source_device_id = d.id AND r.target_device_id = ? AND r.allow_remote_send = 1)
            )
        `).all(requestedTarget, req.device.user_id, req.device.id,
          req.device.id, req.device.id)
      : db.prepare(`
          SELECT d.id FROM sync_routes r JOIN devices d ON d.id = r.target_device_id
          WHERE r.source_device_id = ? AND d.enabled = 1
        `).all(req.device.id);
    if (requestedTarget && routedTargets.length === 0) {
      return jsonError(res, 403, "target_not_authorized", "目标设备未授权此设备向其发送消息");
    }
    // A route can be added after the sender fetched its recipients. That device
    // cannot decrypt an envelope until the sender has wrapped a key for it.
    const keyedTargets = envelopeBody.version === 1 && envelopeBody.algorithm === "ECDH-P256+A256GCM"
      ? routedTargets.filter(({ id }) => Object.hasOwn(envelopeBody.wrappedKeys ?? {}, id))
      : routedTargets;
    const now = Date.now();
    // A device that never comes back (lost phone, wiped app) would otherwise collect a week of
    // ciphertext without bound. Past the cap it is skipped and left out of acceptedTargets.
    const pendingFor = db.prepare(`
      SELECT COUNT(*) AS count FROM message_deliveries
      WHERE target_device_id = ? AND acknowledged_at IS NULL AND expires_at > ?
    `);
    const expiresAt = now + config.messageTtlMs;
    const insert = db.prepare(`
      INSERT OR IGNORE INTO message_deliveries
      (event_id, source_device_id, target_device_id, envelope, created_at, expires_at)
      VALUES (?, ?, ?, ?, ?, ?)
    `);
    const acceptedIds = [];
    const insertedIds = [];
    db.exec("BEGIN IMMEDIATE");
    try {
      for (const target of keyedTargets) {
        if (pendingFor.get(target.id, now).count >= maxPendingPerTarget) continue;
        acceptedIds.push(target.id);
        const result = insert.run(eventId, req.device.id, target.id, envelope, now, expiresAt);
        if (result.changes) insertedIds.push(target.id);
      }
      db.exec("COMMIT");
    } catch (error) {
      db.exec("ROLLBACK");
      throw error;
    }
    for (const targetId of insertedIds) {
      notifyMessageWaiters(messageWaiters, targetId);
    }
    res.status(202).json({ eventId, acceptedTargets: acceptedIds, expiresAt });
  });
  app.get("/api/v1/messages/wait", (req, res) => {
    if (shuttingDown) {
      res.set("Connection", "close");
      return jsonError(res, 503, "server_shutting_down", "服务器正在关闭，请稍后重试");
    }
    const requested = Number.parseInt(req.query.timeout ?? "25", 10) || 25;
    const timeoutSeconds = Math.min(30, Math.max(1, requested));
    const hasPending = () => Boolean(db.prepare(`
      SELECT 1 FROM message_deliveries
      WHERE target_device_id = ? AND acknowledged_at IS NULL AND expires_at > ?
      LIMIT 1
    `).get(req.device.id, Date.now()));
    if (hasPending()) return res.json({ available: true, serverTime: Date.now() });

    // Enforce at most 1 concurrent waiter per deviceId by cleanly evicting any prior waiter.
    const previous = messageWaiters.get(req.device.id);
    if (previous) {
      previous.terminate(409, "waiter_replaced", "此设备已建立新的等待连接，旧连接已关闭");
    }

    let finished = false;
    const cleanup = () => {
      if (messageWaiters.get(req.device.id) === waiter) {
        messageWaiters.delete(req.device.id);
      }
    };
    const finish = (available) => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      cleanup();
      if (!res.headersSent && !res.destroyed) res.json({ available, serverTime: Date.now() });
    };
    const terminate = (status, code, message) => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      cleanup();
      if (!res.headersSent && !res.destroyed) {
        res.set("Connection", "close");
        jsonError(res, status, code, message);
      } else if (!res.destroyed) {
        res.end();
      }
    };
    const waiter = {
      userId: req.device.user_id,
      wake: () => finish(true),
      terminate,
    };
    messageWaiters.set(req.device.id, waiter);
    const timer = setTimeout(() => finish(false), timeoutSeconds * 1000);
    req.on("close", () => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      cleanup();
    });
    // Close the small race between the first query and waiter registration.
    if (hasPending()) finish(true);
  });
  app.get("/api/v1/messages", (req, res) => {
    const after = Math.max(0, Number.parseInt(req.query.after ?? "0", 10) || 0);
    const rows = db.prepare(`
      SELECT m.id, m.event_id, m.source_device_id, d.name AS source_device_name,
             m.envelope, m.created_at, m.expires_at
      FROM message_deliveries m JOIN devices d ON d.id = m.source_device_id
      WHERE m.target_device_id = ? AND m.id > ? AND m.acknowledged_at IS NULL
        AND m.expires_at > ? ORDER BY m.id LIMIT 100
    `).all(req.device.id, after, Date.now());
    res.json({
      messages: rows.map((row) => ({
        deliveryId: row.id,
        eventId: row.event_id,
        sourceDeviceId: row.source_device_id,
        sourceDeviceName: row.source_device_name,
        envelope: JSON.parse(row.envelope),
        createdAt: row.created_at,
        expiresAt: row.expires_at,
      })),
      nextCursor: rows.length ? rows.at(-1).id : after,
    });
  });
  // Acknowledge a page of deliveries in one request. Ids that are unknown, already
  // acknowledged or meant for another device are skipped, so a retry is harmless.
  app.post("/api/v1/messages/ack", (req, res) => {
    const ids = req.body?.deliveryIds;
    if (!Array.isArray(ids) || ids.length === 0 || ids.length > MAX_ACK_BATCH
        || !ids.every((id) => Number.isSafeInteger(id) && id > 0)) {
      return jsonError(res, 400, "invalid_ack", `deliveryIds 必须是 1–${MAX_ACK_BATCH} 个正整数`);
    }
    const acknowledge = db.prepare(`
      UPDATE message_deliveries SET acknowledged_at = ?, envelope = 'null'
      WHERE id = ? AND target_device_id = ? AND acknowledged_at IS NULL
    `);
    const now = Date.now();
    let acknowledged = 0;
    db.exec("BEGIN IMMEDIATE");
    try {
      for (const id of new Set(ids)) acknowledged += acknowledge.run(now, id, req.device.id).changes;
      db.exec("COMMIT");
    } catch (error) {
      db.exec("ROLLBACK");
      throw error;
    }
    res.json({ acknowledged });
  });
  app.post("/api/v1/messages/:id/ack", (req, res) => {
    const result = db.prepare(`
      UPDATE message_deliveries SET acknowledged_at = ?, envelope = 'null'
      WHERE id = ? AND target_device_id = ? AND acknowledged_at IS NULL
    `).run(Date.now(), Number(req.params.id), req.device.id);
    if (!result.changes) return jsonError(res, 404, "not_found", "消息不存在或已确认");
    res.status(204).end();
  });

  app.use((error, req, res, _next) => {
    const isApi = req.path.startsWith("/api/");
    const exposed = Boolean(error?.expose);
    const status = exposed && Number.isInteger(error.status) ? error.status : 500;
    if (!exposed) console.error(error);
    if (isApi) {
      const message = exposed
        ? (error.type === "entity.parse.failed"
          ? "请求体 JSON 格式无效"
          : error.type === "entity.too.large"
            ? "请求体过大"
            : (error.message || "请求失败"))
        : "服务器内部错误，请稍后再试";
      const code = status >= 500
        ? "internal_error"
        : (typeof error.code === "string" && error.code ? error.code : "request_failed");
      return jsonError(res, status, code, message);
    }
    // Web pages show only messages written for people; internal errors stay in the log.
    const message = exposed ? error.message : "请求没有完成，请稍后再试。";
    let user = req.webUser ?? null;
    if (!user) {
      try {
        user = readWebUser(req, db);
      } catch {
        user = null;
      }
    }
    if (user) return res.status(status).send(errorPage(user, message));
    res.status(status).send(loginPage(message));
  });

  return app;
}

// Pages take a notice code, never free text, so a crafted link can't put its own words on them.
const NOTICES = {
  "user-created": "用户已创建",
  "user-toggled": "用户状态已更新",
  "password-reset": "密码已重置，原网页登录会话已失效",
  "device-revoked": "设备已撤销",
  "routes-saved": "同步关系已保存，并自动更新到关联设备",
};

function notice(req) {
  return Object.hasOwn(NOTICES, req.query.notice) ? NOTICES[req.query.notice] : "";
}

function notifyMessageWaiters(waiters, deviceId) {
  const waiter = waiters.get(deviceId);
  if (waiter) waiter.wake();
}

function deviceState(db, device) {
  const devices = db.prepare(`
    SELECT id, name, platform, public_key, last_seen_at, created_at
    FROM devices WHERE user_id = ? AND enabled = 1 ORDER BY created_at
  `).all(device.user_id).map((entry) => ({
    id: entry.id,
    name: entry.name,
    platform: entry.platform,
    publicKey: entry.public_key,
    lastSeenAt: entry.last_seen_at,
    createdAt: entry.created_at,
  }));
  const routes = db.prepare(`
    SELECT source_device_id, target_device_id, allow_remote_send FROM sync_routes
    WHERE source_device_id IN (SELECT id FROM devices WHERE user_id = ?)
  `).all(device.user_id);
  return {
    currentDeviceId: device.id,
    account: device.username,
    devices,
    pushTo: routes.filter((route) => route.source_device_id === device.id).map((route) => route.target_device_id),
    receiveFrom: routes.filter((route) => route.target_device_id === device.id).map((route) => route.source_device_id),
    allowRemoteSendFrom: routes
      .filter((route) => route.source_device_id === device.id && route.allow_remote_send === 1)
      .map((route) => route.target_device_id),
    canRemoteSendTo: routes
      .filter((route) => route.target_device_id === device.id && route.allow_remote_send === 1)
      .map((route) => route.source_device_id),
  };
}

async function authenticateUser(db, username, password) {
  let normalized;
  try {
    normalized = normalizeUsername(username);
  } catch {
    return null;
  }
  const user = db.prepare("SELECT * FROM users WHERE username = ? AND enabled = 1").get(normalized);
  if (!user || !(await verifyPassword(String(password ?? ""), user.password_hash))) return null;
  return user;
}

function requireWebUser(db, role = null) {
  return (req, res, next) => {
    const user = readWebUser(req, db);
    if (!user) return res.redirect("/login");
    if (role && user.role !== role) return res.status(403).send(errorPage(user, "这个页面只有管理员可以打开。"));
    req.webUser = user;
    next();
  };
}

function readWebUser(req, db) {
  const token = parseCookies(req.headers.cookie)[COOKIE_NAME];
  if (!token) return null;
  return db.prepare(`
    SELECT u.id, u.username, u.role, s.csrf_token AS csrf
    FROM sessions s JOIN users u ON u.id = s.user_id
    WHERE s.token_hash = ? AND s.expires_at > ? AND u.enabled = 1
  `).get(tokenHash(token), Date.now()) ?? null;
}

function requireCsrf(req, res, next) {
  if (!req.webUser || !safeEqualText(req.body?.csrf, req.webUser.csrf)) {
    return res.status(403).send(errorPage(req.webUser, "页面已过期，请返回后刷新再试一次。"));
  }
  next();
}

function requireDevice(db, lastSeenThrottleMs) {
  return (req, res, next) => {
    const match = /^Bearer\s+(.+)$/i.exec(req.headers.authorization ?? "");
    if (!match) return jsonError(res, 401, "device_auth_required", "缺少设备令牌");
    const device = db.prepare(`
      SELECT d.*, u.username FROM devices d JOIN users u ON u.id = d.user_id
      WHERE d.token_hash = ? AND d.enabled = 1 AND u.enabled = 1
    `).get(tokenHash(match[1]));
    if (!device) return jsonError(res, 401, "invalid_device_token", "设备令牌无效或已撤销");
    const now = Date.now();
    if (device.last_seen_at == null || now - device.last_seen_at > lastSeenThrottleMs) {
      db.prepare("UPDATE devices SET last_seen_at = ? WHERE id = ?").run(now, device.id);
      device.last_seen_at = now;
    }
    req.device = device;
    next();
  };
}

function revokeDevice(db, deviceId, userId) {
  db.exec("BEGIN IMMEDIATE");
  try {
    const changed = db.prepare("UPDATE devices SET enabled = 0 WHERE id = ? AND user_id = ?")
      .run(deviceId, userId);
    if (changed.changes) {
      db.prepare("DELETE FROM sync_routes WHERE source_device_id = ? OR target_device_id = ?")
        .run(deviceId, deviceId);
      // Ciphertext waiting for a revoked device can never be fetched; don't keep it for the TTL.
      db.prepare("DELETE FROM message_deliveries WHERE target_device_id = ?").run(deviceId);
    }
    db.exec("COMMIT");
    return changed.changes > 0;
  } catch (error) {
    db.exec("ROLLBACK");
    throw error;
  }
}

function requireSecureRequest(req, config) {
  if (!config.allowInsecureHttp && !req.secure) {
    throw userError("账号密码、设备注册码和设备令牌只能通过 HTTPS 发送", 426);
  }
}

function securityHeaders(req, res, next) {
  const headers = {
    "Cache-Control": "no-store",
    "Content-Security-Policy": "default-src 'self'; img-src 'self' data:; style-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
    "Cross-Origin-Opener-Policy": "same-origin",
    "Referrer-Policy": "no-referrer",
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
  };
  if (req.secure) {
    headers["Strict-Transport-Security"] = "max-age=31536000; includeSubDomains";
  }
  res.set(headers);
  next();
}

function cookieOptions(req, config, expiresAt) {
  return {
    httpOnly: true,
    sameSite: "strict",
    secure: req.secure || !config.allowInsecureHttp,
    path: "/",
    expires: new Date(expiresAt),
  };
}

export function parseCookies(header = "") {
  const cookies = Object.create(null);
  if (typeof header !== "string" || !header) return cookies;
  for (const rawPart of header.split(";")) {
    const part = rawPart.trim();
    if (!part) continue;
    const index = part.indexOf("=");
    if (index <= 0) continue;
    const rawName = part.slice(0, index).trim();
    const rawValue = part.slice(index + 1).trim();
    if (!rawName) continue;
    let name;
    let value;
    try {
      name = decodeURIComponent(rawName);
      value = decodeURIComponent(rawValue);
    } catch {
      continue;
    }
    if (name === "__proto__" || name === "constructor" || name === "prototype") continue;
    cookies[name] = value;
  }
  return cookies;
}

function enrollmentUri(baseUrl, code) {
  const query = new URLSearchParams({ server: baseUrl, code });
  return `capsulesms://enroll?${query}`;
}

function jsonError(res, status, code, message) {
  return res.status(status).json({ error: code, message });
}

function asyncHandler(handler) {
  return (req, res, next) => Promise.resolve(handler(req, res, next)).catch(next);
}

export function createBoundedRateTracker({
  windowMs,
  maxAttempts,
  maxEntries = DEFAULT_RATE_LIMIT_MAX_ENTRIES,
}) {
  const attempts = new Map();
  let lastPrune = 0;

  function prune(now) {
    for (const [key, timestamps] of attempts) {
      const last = timestamps[timestamps.length - 1] ?? 0;
      if (now - last >= windowMs) {
        attempts.delete(key);
      }
    }
    lastPrune = now;
  }

  function inspect(key, now) {
    if (attempts.size >= maxEntries || now - lastPrune >= windowMs) {
      prune(now);
    }
    const previous = attempts.get(key) ?? [];
    const recent = previous.filter((time) => now - time < windowMs);
    if (recent.length === 0) {
      attempts.delete(key);
    }
    if (recent.length >= maxAttempts) {
      const oldest = recent[0];
      const retryAfterSeconds = Math.max(1, Math.ceil((oldest + windowMs - now) / 1000));
      return { allowed: false, recent, retryAfterSeconds };
    }
    return { allowed: true, recent, retryAfterSeconds: 0 };
  }

  function record(key, recent, now) {
    if (!attempts.has(key) && attempts.size >= maxEntries) {
      prune(now);
      while (attempts.size >= maxEntries) {
        const oldestKey = attempts.keys().next().value;
        if (oldestKey === undefined) break;
        attempts.delete(oldestKey);
      }
    }
    attempts.delete(key);
    attempts.set(key, [...recent, now]);
  }

  return {
    inspect,
    record,
    get size() {
      return attempts.size;
    },
  };
}

function loginLimiter(config = {}) {
  const windowMs = config.loginRateLimitWindowMs ?? 15 * 60_000;
  const maxEntries = config.rateLimitMaxEntries ?? DEFAULT_RATE_LIMIT_MAX_ENTRIES;
  const ipTracker = createBoundedRateTracker({
    windowMs,
    maxAttempts: config.loginRateLimitMax ?? 20,
    maxEntries,
  });
  const userTracker = createBoundedRateTracker({
    windowMs,
    maxAttempts: config.loginUserRateLimitMax ?? 20,
    maxEntries,
  });

  return (req, res, next) => {
    const now = Date.now();
    const ipKey = req.ip || req.socket?.remoteAddress || "unknown";
    const ipCheck = ipTracker.inspect(ipKey, now);

    const rawUsername = typeof req.body?.username === "string"
      ? req.body.username.trim().toLowerCase().slice(0, 64)
      : "";
    const userCheck = rawUsername ? userTracker.inspect(rawUsername, now) : { allowed: true, recent: [], retryAfterSeconds: 0 };

    if (!ipCheck.allowed || !userCheck.allowed) {
      const retryAfter = Math.max(ipCheck.retryAfterSeconds, userCheck.retryAfterSeconds);
      res.set("Retry-After", String(retryAfter));
      if (req.path.startsWith("/api/")) {
        return jsonError(res, 429, "rate_limited", "尝试次数过多，请稍后再试");
      }
      return res.status(429).type("html").send(loginPage("尝试次数过多，请稍后再试"));
    }

    ipTracker.record(ipKey, ipCheck.recent, now);
    if (rawUsername) userTracker.record(rawUsername, userCheck.recent, now);
    next();
  };
}

function deviceApiLimiter(config = {}) {
  const tracker = createBoundedRateTracker({
    windowMs: config.deviceRateLimitWindowMs ?? 60_000,
    maxAttempts: config.deviceRateLimitMax ?? 120,
    maxEntries: config.rateLimitMaxEntries ?? DEFAULT_RATE_LIMIT_MAX_ENTRIES,
  });
  return (req, res, next) => {
    const now = Date.now();
    const key = req.device.id;
    const check = tracker.inspect(key, now);
    if (!check.allowed) {
      res.set("Retry-After", String(check.retryAfterSeconds));
      return jsonError(res, 429, "rate_limited", "设备请求过于频繁，请稍后再试");
    }
    tracker.record(key, check.recent, now);
    next();
  };
}
