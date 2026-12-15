import { resolve } from "node:path";
import { createApp } from "./app.js";
import { ensureAdmin, openDatabase } from "./db.js";

const SHUTDOWN_HARD_DEADLINE_MS = 5_000;

const config = {
  host: process.env.HOST || "127.0.0.1",
  port: integerEnv("PORT", 8787),
  publicBaseUrl: normalizeBaseUrl(process.env.PUBLIC_BASE_URL || "http://127.0.0.1:8787"),
  sessionTtlMs: integerEnv("SESSION_TTL_HOURS", 12) * 60 * 60 * 1000,
  messageTtlMs: integerEnv("MESSAGE_TTL_HOURS", 168) * 60 * 60 * 1000,
  allowInsecureHttp: process.env.ALLOW_INSECURE_HTTP === "1",
  trustProxy: process.env.TRUST_PROXY === "1",
};

const adminUsername = process.env.ADMIN_USERNAME;
const adminPassword = process.env.ADMIN_PASSWORD;
if (!adminUsername || !adminPassword) {
  throw new Error("首次启动必须设置 ADMIN_USERNAME 和 ADMIN_PASSWORD（至少 12 个字符）");
}
if (!config.allowInsecureHttp && !config.publicBaseUrl.startsWith("https://")) {
  throw new Error("PUBLIC_BASE_URL 必须使用 HTTPS；本机调试可显式设置 ALLOW_INSECURE_HTTP=1");
}
if (config.trustProxy && config.allowInsecureHttp) {
  console.warn(
    "WARNING: TRUST_PROXY=1 is enabled alongside ALLOW_INSECURE_HTTP=1. "
    + "Only enable TRUST_PROXY=1 behind an HTTP reverse proxy (such as Caddy or Tailscale Serve) "
    + "that overwrites X-Forwarded-For / X-Forwarded-Proto; never behind a raw TCP proxy.",
  );
}
if (config.trustProxy && config.host !== "127.0.0.1" && config.host !== "::1" && config.host !== "localhost") {
  console.warn(
    `WARNING: TRUST_PROXY=1 with HOST=${config.host}. Ensure only your trusted reverse proxy can reach port ${config.port}.`,
  );
}

const dbPath = process.env.DATABASE_PATH === ":memory:"
  ? ":memory:"
  : resolve(process.env.DATABASE_PATH || "./data/capsule-sms.sqlite");
const db = openDatabase(dbPath);
const admin = await ensureAdmin(db, adminUsername, adminPassword);
if (admin.created) console.info(`Created administrator: ${adminUsername}`);

const app = createApp({ db, config });
const server = app.listen(config.port, config.host, () => {
  const address = server.address();
  const actualPort = typeof address === "object" && address ? address.port : config.port;
  console.info(`Capsule SMS Sync listening on ${config.host}:${actualPort}`);
  console.info(`Public URL: ${config.publicBaseUrl}`);
});

let shuttingDown = false;
let dbClosed = false;
function closeDbSafely() {
  if (dbClosed) return;
  dbClosed = true;
  try {
    db.close();
  } catch (error) {
    console.error("Failed to close SQLite database cleanly:", error);
  }
}

function shutdown(signal) {
  if (shuttingDown) return;
  shuttingDown = true;
  console.info(`${signal}: shutting down`);
  // Immediately wake and close active /api/v1/messages/wait responses (503 + Connection: close)
  // and stop background cleanup timers so shutdown finishes well before systemd TimeoutStopSec=20s.
  app.closeWaiters();
  const forceTimer = setTimeout(() => {
    console.warn("Graceful shutdown deadline reached; forcing remaining connections closed");
    server.closeAllConnections();
    closeDbSafely();
    process.exit(0);
  }, SHUTDOWN_HARD_DEADLINE_MS);
  forceTimer.unref();

  server.close(() => {
    clearTimeout(forceTimer);
    closeDbSafely();
    process.exit(0);
  });
  server.closeIdleConnections();
}
process.on("SIGINT", () => shutdown("SIGINT"));
process.on("SIGTERM", () => shutdown("SIGTERM"));

function integerEnv(name, fallback) {
  const value = Number.parseInt(process.env[name] ?? String(fallback), 10);
  if (!Number.isSafeInteger(value) || value < 0 || (name !== "PORT" && value === 0)) {
    throw new Error(`${name} 必须为正整数`);
  }
  return value;
}

function normalizeBaseUrl(value) {
  const url = new URL(value);
  url.pathname = url.pathname.replace(/\/$/, "");
  url.search = "";
  url.hash = "";
  return url.toString().replace(/\/$/, "");
}
