import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { authApi } from "../services/api.js";
import { useAuth } from "../context/AuthContext.jsx";
import toast from "react-hot-toast";
import { Activity, Loader2 } from "lucide-react";

export default function Register() {
  const [form, setForm] = useState({ name: "", email: "", password: "", role: "student" });
  const [loading, setLoading] = useState(false);
  const navigate = useNavigate();
  const { login } = useAuth();

  const submit = async (e) => {
    e.preventDefault();
    setLoading(true);
    try {
      const { data } = await authApi.register(form);
      const token = data.token;
      const user = data.user || { ...form, _id: data._id };
      if (token && user) {
        login(token, user);
        toast.success("Account created");
        navigate(`/${user.role}`);
      } else {
        toast.success("Registered. Please log in.");
        navigate("/login");
      }
    } catch (err) {
      toast.error(err.response?.data?.message || "Registration failed");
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
            <h1 className="text-2xl font-bold">Create account</h1>
            <p className="text-xs text-nexus-muted">Join the clearance protocol</p>
          </div>
        </div>

        <form onSubmit={submit} className="space-y-4">
          <div>
            <label className="text-xs text-nexus-muted">Full name</label>
            <input className="nx-input mt-1" required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
          </div>
          <div>
            <label className="text-xs text-nexus-muted">Email</label>
            <input className="nx-input mt-1" type="email" required value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} />
          </div>
          <div>
            <label className="text-xs text-nexus-muted">Password</label>
            <input className="nx-input mt-1" type="password" required minLength={6} value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
          </div>
          <div>
            <label className="text-xs text-nexus-muted">Role</label>
            <select className="nx-input mt-1" value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value })}>
              <option value="student">Student</option>
              <option value="lab">Lab In-charge</option>
              <option value="hod">HOD</option>
              <option value="principal">Principal</option>
            </select>
          </div>
          <button disabled={loading} className="nx-btn-primary w-full justify-center">
            {loading && <Loader2 className="w-4 h-4 animate-spin" />} Create account
          </button>
        </form>

        <p className="text-sm text-nexus-muted mt-6 text-center">
          Already have an account? <Link to="/login" className="text-nexus-accent hover:underline">Sign in</Link>
        </p>
      </div>
    </div>
  );
}
