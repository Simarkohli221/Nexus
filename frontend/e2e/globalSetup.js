// Starts the stubs and the real Spring Boot backend (built jar) on the PostgreSQL TEST
// database, and removes the users the run created afterwards. Credentials are read from
// backend-spring/.env (NEXUS_TEST_DB_*) or the environment and are never printed.
import { spawn } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import pg from "pg";
import { startAiStub, startRazorpayStub, RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET } from "./stubs.js";

export const E2E_EMAIL_DOMAIN = "e2e.nexus.test";

const here = path.dirname(fileURLToPath(import.meta.url));
const backendDir = path.resolve(here, "../../backend-spring");

function readEnvFile(file) {
  const values = {};
  if (!fs.existsSync(file)) return values;
  for (const raw of fs.readFileSync(file, "utf8").split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith("#") || !line.includes("=")) continue;
    const i = line.indexOf("=");
    values[line.slice(0, i).trim()] = line.slice(i + 1).trim().replace(/^(['"])(.*)\1$/, "$2");
  }
  return values;
}

export function testDatabase() {
  const file = readEnvFile(path.join(backendDir, ".env"));
  const get = (k) => process.env[k] || file[k];
  const url = get("NEXUS_TEST_DB_URL");
  if (!url) {
    throw new Error("NEXUS_TEST_DB_URL is not set (backend-spring/.env or environment): the E2E suite needs the test database");
  }
  return { url, username: get("NEXUS_TEST_DB_USERNAME") || "", password: get("NEXUS_TEST_DB_PASSWORD") || "" };
}

/** pg client for the test database (cleanup and staff role setup only). */
export function pgClient(db = testDatabase()) {
  const m = db.url.match(/^jdbc:postgresql:\/\/([^:/?]+)(?::(\d+))?\/([^?]+)/);
  if (!m) throw new Error("NEXUS_TEST_DB_URL is not a jdbc:postgresql URL");
  return new pg.Client({ host: m[1], port: Number(m[2] || 5432), database: m[3], user: db.username, password: db.password });
}

async function waitForHealth(url, child, timeoutMs) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error(`Backend exited early with code ${child.exitCode}`);
    try {
      const res = await fetch(url);
      if (res.ok) return;
    } catch {
      /* not up yet */
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error("Backend did not become healthy in time");
}

async function deleteE2eData() {
  const client = pgClient();
  await client.connect();
  try {
    const ids = `select id from users where email like '%@${E2E_EMAIL_DOMAIN}'`;
    await client.query(`delete from payment_webhook_events where razorpay_order_id in
      (select razorpay_order_id from payments where student_id in (${ids}))`);
    await client.query(`delete from payments where student_id in (${ids})`);
    await client.query(`delete from applications where student_id in (${ids})`);
    await client.query(`delete from dues where student_id in (${ids})`);
    await client.query(`delete from users where email like '%@${E2E_EMAIL_DOMAIN}'`);
  } finally {
    await client.end();
  }
}

export default async function setup({ provide }) {
  const port = process.env.NEXUS_E2E_PORT || "5099";
  const db = testDatabase();
  const jar = fs.readdirSync(path.join(backendDir, "target"), { withFileTypes: true })
    .map((d) => d.name).find((n) => /^nexus-backend-.*\.jar$/.test(n) && !n.endsWith(".original"));
  if (!jar) throw new Error("Backend jar not found: build it first (backend-spring: .\\mvnw.cmd -DskipTests package)");

  await deleteE2eData();
  const ai = await startAiStub();
  const razorpay = await startRazorpayStub();
  const storage = fs.mkdtempSync(path.join(os.tmpdir(), "nexus-e2e-storage-"));
  const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin", "java") : "java";

  const args = [
    "-jar", path.join(backendDir, "target", jar),
    "--spring.profiles.active=e2e",
    `--server.port=${port}`,
    `--spring.datasource.url=${db.url}`,
    `--nexus.documents.storage-dir=${storage}`,
    `--nexus.ai.openrouter.base-url=${ai.url}`,
    "--nexus.ai.openrouter.api-key=e2e-stub-key",
    `--nexus.payments.razorpay.base-url=${razorpay.url}/v1`,
    `--nexus.payments.razorpay.key-id=${RAZORPAY_KEY_ID}`,
    "--nexus.payments.mock-enabled=false",
    "--nexus.notifications.enabled=false",
    "--nexus.notifications.reminders.enabled=false",
    "--nexus.certificate.institution-name=Nexus E2E Institute",
    "--nexus.certificate.verification-base-url=http://localhost:5173/verify",
    "--logging.level.root=WARN",
    "--spring.main.banner-mode=off",
  ];
  // Secrets go through the child's environment, not its command line.
  const env = {
    ...process.env,
    SPRING_DATASOURCE_USERNAME: db.username,
    SPRING_DATASOURCE_PASSWORD: db.password,
    NEXUS_JWT_SECRET: crypto.randomBytes(48).toString("hex"),
    NEXUS_RAZORPAY_KEY_SECRET: RAZORPAY_KEY_SECRET,
  };
  const log = fs.createWriteStream(path.join(here, "backend-e2e.log"));
  const child = spawn(java, args, { cwd: backendDir, env, stdio: ["ignore", "pipe", "pipe"] });
  child.stdout.pipe(log);
  child.stderr.pipe(log);

  try {
    await waitForHealth(`http://127.0.0.1:${port}/api/health`, child, 120000);
  } catch (e) {
    child.kill();
    ai.close();
    razorpay.close();
    throw new Error(`${e.message}; see frontend/e2e/backend-e2e.log`);
  }
  provide("razorpayControl", `${razorpay.url}/__control/payments`);

  return async () => {
    child.kill();
    ai.close();
    razorpay.close();
    await deleteE2eData();
    fs.rmSync(storage, { recursive: true, force: true });
  };
}
