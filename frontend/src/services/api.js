import axios from "axios";

// Spring Boot backend (serves /api on port 5000). Override with VITE_API_URL.
export const API_BASE = import.meta.env.VITE_API_URL || "http://localhost:5000/api";

const api = axios.create({
  baseURL: API_BASE,
});

api.interceptors.request.use((config) => {
  const token = localStorage.getItem("nexus_token");
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

// Listeners told when the session ends because the server rejected the token.
const sessionExpiredListeners = new Set();
export const onSessionExpired = (listener) => {
  sessionExpiredListeners.add(listener);
  return () => sessionExpiredListeners.delete(listener);
};

api.interceptors.response.use(
  (res) => res,
  (err) => {
    const url = err.config?.url || "";
    // A failed login is not an expired session.
    if (err.response?.status === 401 && !url.startsWith("/auth/login")) {
      localStorage.removeItem("nexus_token");
      localStorage.removeItem("nexus_user");
      sessionExpiredListeners.forEach((l) => l());
    }
    return Promise.reject(err);
  }
);

const blobText = (blob) =>
  typeof blob.text === "function"
    ? blob.text()
    : new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(reader.result);
        reader.onerror = () => reject(reader.error);
        reader.readAsText(blob);
      });

/**
 * The server's error message. Blob downloads (documents, certificate, ZIP) receive their
 * JSON error body as a Blob, so it is read and parsed here.
 */
export const errorMessage = async (err, fallback) => {
  const data = err?.response?.data;
  if (typeof Blob !== "undefined" && data instanceof Blob) {
    try {
      const parsed = JSON.parse(await blobText(data));
      if (parsed?.message) return parsed.message;
    } catch {
      /* not JSON */
    }
    return fallback;
  }
  return data?.message || fallback;
};

// AUTH
export const authApi = {
  login: (data) => api.post("/auth/login", data),
  register: (data) => api.post("/auth/register", data),
  me: () => api.get("/auth/me"),
  logout: () => api.post("/auth/logout"),
};

// APPLICATIONS
export const applicationApi = {
  create: () => api.post("/applications"),
  list: () => api.get("/applications"),
  approve: (id, comment) => api.put(`/applications/${id}/approve`, { comment }),
  reject: (id, reason) => api.put(`/applications/${id}/reject`, { reason }),
  upload: (id, formData) => api.post(`/applications/${id}/upload`, formData),
  reanalyze: (id, type) => api.post(`/applications/${id}/documents/${type}/analyze`),
  // Documents are private: fetched with the bearer token via their API path (documents[].url).
  document: (url) => api.get(url, { responseType: "blob" }),
};

// DUES
export const duesApi = {
  get: (studentId) => api.get(`/dues/${studentId}`),
  set: (data) => api.post("/dues", data),
};

// PAYMENT (Razorpay). The server computes the amount from the caller's dues.
export const paymentApi = {
  createOrder: () => api.post("/payment/create-order"),
  verify: (data) => api.post("/payment/verify", data),
};

// CERTIFICATE / VERIFY / ZIP
export const certificateApi = {
  download: (id) => api.get(`/certificate/${id}`, { responseType: "blob" }),
  verify: (id) => api.get(`/verify/${id}`),
  zip: (id) => api.get(`/zip/${id}`, { responseType: "blob" }),
};

// CSV (lab): studentId,libraryDue,labDue,feesDue
export const csvApi = {
  upload: (formData) => api.post("/csv/upload", formData),
};

export default api;
