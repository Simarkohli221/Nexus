# NEXUS — Frontend

Production-ready React frontend for the NEXUS Automated Clearance Protocol.

## ✨ Features
- JWT auth with role-based protected routes (`student`, `lab`, `hod`, `principal`)
- Role-specific dashboards
- Live status heatmap (Student → Lab → HOD → Principal)
- Drag-and-drop document vault (ID / Library / Lab)
- Razorpay Checkout payment flow (key and amount come from the backend)
- Certificate (PDF) + ZIP locker downloads
- Lab CSV bulk dues upload
- Public certificate verification page (`/verify/:id`) for QR codes

## 🚀 Getting started

```bash
cd frontend
npm install
npm run dev
```

## 📁 Structure

```
frontend/
├─ index.html
├─ package.json
├─ vite.config.js
├─ tailwind.config.js
├─ postcss.config.js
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
The **/register** screen creates student accounts only. Lab, HOD and Principal accounts are created on the backend (`backend-spring/scripts/provision-staff.ps1`), and `backend-spring/scripts/seed-dev.ps1` creates sample accounts for every role. See the root `README.md` for full setup.

## 📦 Build
```bash
npm run build
npm run preview
```