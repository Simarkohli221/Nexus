import { afterEach, describe, expect, it, vi } from "vitest";
import api, { API_BASE, applicationApi, authApi, errorMessage, onSessionExpired, paymentApi } from "./api.js";

const originalAdapter = api.defaults.adapter;
afterEach(() => {
  api.defaults.adapter = originalAdapter;
});

/** Replaces the network: records each request and answers with `respond(config)`. */
const intercept = (respond) => {
  const seen = [];
  api.defaults.adapter = async (config) => {
    seen.push(config);
    const { status = 200, data = {} } = respond(config);
    if (status >= 400) {
      const error = new Error(`HTTP ${status}`);
      error.config = config;
      error.response = { status, data, config };
      throw error;
    }
    return { status, data, headers: {}, config, statusText: "OK" };
  };
  return seen;
};

describe("api client", () => {
  it("talks to the configured Spring Boot API", () => {
    expect(API_BASE).toBe("http://api.test/api");
  });

  it("sends the stored token as a bearer header", async () => {
    localStorage.setItem("nexus_token", "abc.def.ghi");
    const seen = intercept(() => ({ data: [] }));
    await applicationApi.list();
    expect(seen[0].url).toBe("/applications");
    expect(seen[0].headers.Authorization).toBe("Bearer abc.def.ghi");
  });

  it("ends the session when the server rejects the token", async () => {
    localStorage.setItem("nexus_token", "expired");
    localStorage.setItem("nexus_user", "{}");
    const listener = vi.fn();
    const unsubscribe = onSessionExpired(listener);
    intercept(() => ({ status: 401, data: { message: "Token expired" } }));
    await expect(applicationApi.list()).rejects.toThrow();
    expect(localStorage.getItem("nexus_token")).toBeNull();
    expect(listener).toHaveBeenCalledOnce();
    unsubscribe();
  });

  it("does not treat a failed login as an expired session", async () => {
    localStorage.setItem("nexus_token", "still-valid");
    const listener = vi.fn();
    const unsubscribe = onSessionExpired(listener);
    intercept(() => ({ status: 401, data: { message: "Invalid credentials" } }));
    await expect(authApi.login({ email: "a@b.c", password: "x" })).rejects.toThrow();
    expect(localStorage.getItem("nexus_token")).toBe("still-valid");
    expect(listener).not.toHaveBeenCalled();
    unsubscribe();
  });

  it("uses the Spring endpoints and bodies", async () => {
    const seen = intercept(() => ({ data: {} }));
    await paymentApi.createOrder();
    await applicationApi.reject("a1", "Missing receipt");
    await applicationApi.reanalyze("a1", "lab");
    expect(seen.map((c) => `${c.method} ${c.url}`)).toEqual([
      "post /payment/create-order",
      "put /applications/a1/reject",
      "post /applications/a1/documents/lab/analyze",
    ]);
    expect(JSON.parse(seen[1].data)).toEqual({ reason: "Missing receipt" });
  });

  it("reads JSON error messages from blob responses", async () => {
    const blob = new Blob([JSON.stringify({ message: "Certificate not available" })], { type: "application/json" });
    expect(await errorMessage({ response: { data: blob } }, "fallback")).toBe("Certificate not available");
    expect(await errorMessage({ response: { data: new Blob(["<html>"]) } }, "fallback")).toBe("fallback");
    expect(await errorMessage({ response: { data: { message: "Plain" } } }, "fallback")).toBe("Plain");
    expect(await errorMessage(new Error("network"), "fallback")).toBe("fallback");
  });
});
