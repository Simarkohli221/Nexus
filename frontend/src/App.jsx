import { Navigate, Route, Routes } from "react-router-dom";
import { useAuth } from "./context/AuthContext.jsx";
import Login from "./pages/Login.jsx";
import Register from "./pages/Register.jsx";
import StudentDashboard from "./pages/student/StudentDashboard.jsx";
import LabDashboard from "./pages/lab/LabDashboard.jsx";
import HodDashboard from "./pages/hod/HodDashboard.jsx";
import PrincipalDashboard from "./pages/principal/PrincipalDashboard.jsx";
import VerifyCertificate from "./pages/VerifyCertificate.jsx";
import DashboardLayout from "./components/layout/DashboardLayout.jsx";
import NotFound from "./pages/NotFound.jsx";

const ProtectedRoute = ({ children, roles }) => {
  const { user, loading } = useAuth();
  if (loading) return <div className="min-h-screen flex items-center justify-center text-nexus-muted">Loading…</div>;
  if (!user) return <Navigate to="/login" replace />;
  if (roles && !roles.includes(user.role)) return <Navigate to="/" replace />;
  return children;
};

const RoleRedirect = () => {
  const { user } = useAuth();
  if (!user) return <Navigate to="/login" replace />;
  switch (user.role) {
    case "student": return <Navigate to="/student" replace />;
    case "lab": return <Navigate to="/lab" replace />;
    case "hod": return <Navigate to="/hod" replace />;
    case "principal": return <Navigate to="/principal" replace />;
    default: return <Navigate to="/login" replace />;
  }
};

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route path="/register" element={<Register />} />
      <Route path="/verify/:id" element={<VerifyCertificate />} />

      <Route element={<ProtectedRoute><DashboardLayout /></ProtectedRoute>}>
        <Route path="/student" element={<ProtectedRoute roles={["student"]}><StudentDashboard /></ProtectedRoute>} />
        <Route path="/lab" element={<ProtectedRoute roles={["lab"]}><LabDashboard /></ProtectedRoute>} />
        <Route path="/hod" element={<ProtectedRoute roles={["hod"]}><HodDashboard /></ProtectedRoute>} />
        <Route path="/principal" element={<ProtectedRoute roles={["principal"]}><PrincipalDashboard /></ProtectedRoute>} />
      </Route>

      <Route path="/" element={<RoleRedirect />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}
