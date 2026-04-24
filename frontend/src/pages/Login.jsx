import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { useAuth } from "../context/AuthContext.jsx";
import { authApi } from "../services/api.js";
import toast from "react-hot-toast";
import { Activity, Lock, Mail, Loader2 } from "lucide-react";

export default function Login() {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [loading, setLoading] = useState(false);
  const { login } = useAuth();
  const navigate = useNavigate();

  const submit = async (e) => {
    e.preventDefault();
    setLoading(true);
    try {
      const { data } = await authApi.login({ email, password });
      const token = data.token || data.accessToken;
      const user = data.user || { email, role: data.role, name: data.name, _id: data._id };
      if (!token || !user?.role) throw new Error("Invalid login response");
      login(token, user);
      toast.success(`Welcome, ${user.name || user.email}`);
      navigate(`/${user.role === "student" ? "student" : user.role}`);
    } catch (err) {
      toast.error(err.response?.data?.message || err.message || "Login failed");
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen flex items-center justify-center px-4">
      <div className="w-full max-w-md nx-card p-8">
        <div className="flex items-center gap-3 mb-6">
          <div className="w-12 h-12 rounded-xl bg-gradient-to-br from-nexus-accent to-nexus-accent2 flex items-center justify-center shadow-glow">
            <Activity className="w-6 h-6 text-white" />
          </div>
          <div>
            <h1 className="text-2xl font-bold">NEXUS</h1>
            <p className="text-xs text-nexus-muted">Automated Clearance Protocol</p>
          </div>
        </div>

        <h2 className="text-xl font-semibold mb-1">Sign in</h2>
        <p className="text-sm text-nexus-muted mb-6">Access your clearance workspace</p>

        <form onSubmit={submit} className="space-y-4">
          <div>
            <label className="text-xs text-nexus-muted">Email</label>
            <div className="relative mt-1">
              <Mail className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-nexus-muted" />
              <input className="nx-input pl-9" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@college.edu" />
            </div>
          </div>
          <div>
            <label className="text-xs text-nexus-muted">Password</label>
            <div className="relative mt-1">
              <Lock className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-nexus-muted" />
              <input className="nx-input pl-9" type="password" required value={password} onChange={(e) => setPassword(e.target.value)} placeholder="••••••••" />
            </div>
          </div>
          <button disabled={loading} className="nx-btn-primary w-full justify-center">
            {loading && <Loader2 className="w-4 h-4 animate-spin" />}
            Sign in
          </button>
        </form>

        <p className="text-sm text-nexus-muted mt-6 text-center">
          New here? <Link to="/register" className="text-nexus-accent hover:underline">Create an account</Link>
        </p>
      </div>
    </div>
  );
}
