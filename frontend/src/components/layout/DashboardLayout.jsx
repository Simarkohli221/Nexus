import { Outlet, NavLink, useNavigate } from "react-router-dom";
import { useAuth } from "../../context/AuthContext.jsx";
import {
  LayoutDashboard, FileCheck2, ShieldCheck, GraduationCap,
  LogOut, Activity, Menu, X
} from "lucide-react";
import { useState } from "react";

const navByRole = {
  student: [{ to: "/student", label: "My Clearance", icon: LayoutDashboard }],
  lab: [{ to: "/lab", label: "Lab Review", icon: FileCheck2 }],
  hod: [{ to: "/hod", label: "HOD Review", icon: ShieldCheck }],
  principal: [{ to: "/principal", label: "Principal Office", icon: GraduationCap }],
};

export default function DashboardLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const items = navByRole[user?.role] || [];

  const handleLogout = () => {
    logout();
    navigate("/login");
  };

  return (
    <div className="min-h-screen flex">
      {/* Sidebar */}
      <aside className={`${open ? "translate-x-0" : "-translate-x-full"} md:translate-x-0 fixed md:static z-40 inset-y-0 left-0 w-72 bg-nexus-panel/90 backdrop-blur border-r border-nexus-border p-5 flex flex-col transition-transform`}>
        <div className="flex items-center gap-3 mb-8">
          <div className="w-10 h-10 rounded-xl bg-gradient-to-br from-nexus-accent to-nexus-accent2 flex items-center justify-center shadow-glow">
            <Activity className="w-5 h-5 text-white" />
          </div>
          <div>
            <div className="font-bold text-lg leading-tight">NEXUS</div>
            <div className="text-xs text-nexus-muted">Clearance Protocol</div>
          </div>
          <button className="ml-auto md:hidden text-nexus-muted" onClick={() => setOpen(false)}><X size={20} /></button>
        </div>

        <nav className="space-y-1 flex-1">
          {items.map((it) => (
            <NavLink
              key={it.to}
              to={it.to}
              onClick={() => setOpen(false)}
              className={({ isActive }) =>
                `flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm transition ${
                  isActive ? "bg-nexus-accent/15 text-white border border-nexus-accent/30" : "text-nexus-muted hover:bg-nexus-card hover:text-white"
                }`
              }
            >
              <it.icon size={18} /> {it.label}
            </NavLink>
          ))}
        </nav>

        <div className="mt-6 p-4 rounded-xl bg-nexus-card border border-nexus-border">
          <div className="text-xs text-nexus-muted">Signed in as</div>
          <div className="font-semibold truncate">{user?.name || user?.email}</div>
          <div className="text-xs uppercase tracking-wider mt-1 text-nexus-accent">{user?.role}</div>
          <button onClick={handleLogout} className="nx-btn-ghost w-full mt-4 justify-center">
            <LogOut size={16} /> Logout
          </button>
        </div>
      </aside>

      {/* Main */}
      <div className="flex-1 flex flex-col min-w-0">
        <header className="h-16 border-b border-nexus-border bg-nexus-panel/60 backdrop-blur flex items-center px-5 sticky top-0 z-30">
          <button className="md:hidden mr-3 text-nexus-muted" onClick={() => setOpen(true)}><Menu size={22} /></button>
          <div>
            <div className="text-sm text-nexus-muted">Welcome back</div>
            <div className="font-semibold leading-tight">{user?.name || "User"}</div>
          </div>
          <div className="ml-auto flex items-center gap-2 text-xs text-nexus-muted">
            <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse" /> Live
          </div>
        </header>
        <main className="p-5 md:p-8 flex-1">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
