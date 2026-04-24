# NEXUS — Frontend

Production-ready React (Vite) frontend for the NEXUS Automated Clearance Protocol.

## ✨ Features
- JWT auth with role-based protected routes (`student`, `lab`, `hod`, `principal`)
- Role-specific dashboards
- Live status heatmap (Student → Lab → HOD → Principal)
- Drag-and-drop document vault (ID / Library / Lab)
- Razorpay payment flow (with mock fallback)
- Certificate (PDF) + ZIP locker downloads
- Lab CSV bulk dues upload
- Public certificate verification page (`/verify/:id`) for QR codes

## 🚀 Getting started

```bash
cd frontend
npm install
npm run dev
```

App runs at **http://localhost:5173** and talks to the backend at **http://localhost:5000/api**.

To change the backend URL, edit `frontend/.env`:

```
VITE_API_URL=http://localhost:5000/api
```

## 📁 Structure

```
frontend/
├─ index.html
├─ package.json
├─ vite.config.js
├─ tailwind.config.js
├─ postcss.config.js
├─ .env
└─ src/
   ├─ main.jsx
   ├─ App.jsx
   ├─ index.css
   ├─ context/AuthContext.jsx
   ├─ services/api.js
   ├─ components/
   │  ├─ layout/DashboardLayout.jsx
   │  ├─ StatusHeatmap.jsx
   │  ├─ DocumentUpload.jsx
   │  ├─ ReviewTable.jsx
   │  └─ StatCard.jsx
   └─ pages/
      ├─ Login.jsx
      ├─ Register.jsx
      ├─ NotFound.jsx
      ├─ VerifyCertificate.jsx
      ├─ student/StudentDashboard.jsx
      ├─ lab/LabDashboard.jsx
      ├─ hod/HodDashboard.jsx
      └─ principal/PrincipalDashboard.jsx
```

## 🔐 Auth flow
On login the JWT token + user object are stored in `localStorage` (`nexus_token`, `nexus_user`) and attached to every Axios request via an interceptor. Users are redirected to their role's dashboard automatically.

## 🧪 Test users
Register users via the **/register** screen with the desired role, then log in.

## 📦 Build
```bash
npm run build
npm run preview
```
