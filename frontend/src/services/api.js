import axios from "axios";

const API_BASE = import.meta.env.VITE_API_URL || "http://localhost:5000/api";

const api = axios.create({
  baseURL: API_BASE,
});

api.interceptors.request.use((config) => {
  const token = localStorage.getItem("nexus_token");
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

api.interceptors.response.use(
  (res) => res,
  (err) => {
    if (err.response?.status === 401) {
      localStorage.removeItem("nexus_token");
      localStorage.removeItem("nexus_user");
    }
    return Promise.reject(err);
  }
);

// AUTH
export const authApi = {
  login: (data) => api.post("/auth/login", data),
  register: (data) => api.post("/auth/register", data),
};

// APPLICATIONS
export const applicationApi = {
  create: (data) => api.post("/applications", data),
  list: () => api.get("/applications"),
  approve: (id, comment) => api.put(`/applications/${id}/approve`, { comment }),
  reject: (id, comment) => api.put(`/applications/${id}/reject`, { comment }),
  upload: (id, formData) =>
    api.post(`/applications/${id}/upload`, formData, {
      headers: { "Content-Type": "multipart/form-data" },
    }),
  // Documents are private: fetched with the bearer token via their API path (documents[].url).
  document: (url) => api.get(url, { responseType: "blob" }),
};

// DUES
export const duesApi = {
  create: (data) => api.post("/dues", data),
  get: (studentId) => api.get(`/dues/${studentId}`),
};

// PAYMENT
export const paymentApi = {
  createOrder: (data) => api.post("/payment/createOrder", data),
  verify: (data) => api.post("/payment/verify", data),
};

// CERTIFICATE / VERIFY / ZIP
export const certificateApi = {
  download: (id) =>
    api.get(`/certificate/${id}`, { responseType: "blob" }),
  verify: (id) => api.get(`/verify/${id}`),
  zip: (id) => api.get(`/zip/${id}`, { responseType: "blob" }),
};

// CSV
export const csvApi = {
  upload: (formData) =>
    api.post("/csv/upload", formData, {
      headers: { "Content-Type": "multipart/form-data" },
    }),
};

export default api;
