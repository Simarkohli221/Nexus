import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

// Component and client tests (jsdom). The full-stack suite is vitest.e2e.config.js.
export default defineConfig({
  plugins: [react()],
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.{js,jsx}"],
    setupFiles: ["src/test/setup.js"],
    env: { VITE_API_URL: "http://api.test/api" },
  },
});
