// The API client runs in Node: an in-memory localStorage, and axios's fetch adapter so
// FormData uploads and Blob downloads behave as in the browser.
import api from "../src/services/api.js";

const store = new Map();
globalThis.localStorage = {
  getItem: (k) => (store.has(k) ? store.get(k) : null),
  setItem: (k, v) => store.set(k, String(v)),
  removeItem: (k) => store.delete(k),
  clear: () => store.clear(),
};
api.defaults.adapter = "fetch";

// In a browser axios leaves a FormData upload's Content-Type to the browser, which adds the
// multipart boundary. In Node it would send "multipart/form-data" without one; `false`
// makes axios leave the header to fetch, as the browser does.
api.interceptors.request.use((config) => {
  if (config.data instanceof FormData) config.headers.setContentType(false);
  return config;
});

// Failures name the request and the server's message.
api.interceptors.response.use(
  (res) => res,
  (err) => {
    const message = err.response?.data?.message;
    err.message = `${err.message} (${err.config?.method?.toUpperCase()} ${err.config?.url}${message ? `: ${message}` : ""})`;
    return Promise.reject(err);
  }
);
