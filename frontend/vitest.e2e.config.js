import { defineConfig } from "vitest/config";

const port = process.env.NEXUS_E2E_PORT || "5099";

/**
 * Full-stack tests: the real Spring Boot backend (built jar) on the PostgreSQL test database,
 * driven through the frontend's own API client. Only Razorpay and the AI provider are
 * replaced by local stubs (e2e/stubs.js); see e2e/README.md.
 */
export default defineConfig({
  test: {
    environment: "node",
    include: ["e2e/**/*.e2e.test.js"],
    globalSetup: ["e2e/globalSetup.js"],
    setupFiles: ["e2e/setup.js"],
    env: { VITE_API_URL: `http://127.0.0.1:${port}/api`, NEXUS_E2E_PORT: port },
    testTimeout: 120000,
    hookTimeout: 180000,
    fileParallelism: false,
  },
});
