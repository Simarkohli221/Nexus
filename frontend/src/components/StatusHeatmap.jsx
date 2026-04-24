import { CheckCircle2, Clock, XCircle, User, FlaskConical, ShieldCheck, GraduationCap } from "lucide-react";

const STAGES = [
  { key: "student", label: "Student", icon: User },
  { key: "lab", label: "Lab", icon: FlaskConical },
  { key: "hod", label: "HOD", icon: ShieldCheck },
  { key: "principal", label: "Principal", icon: GraduationCap },
];

/**
 * status: pending | approved | rejected | blocked
 * currentStage: lab | hod | principal | completed
 * timeline: [{ role, action, comment, date }]
 */
export default function StatusHeatmap({ status, currentStage, timeline = [] }) {
  const stageState = (key) => {
    if (key === "student") return "approved"; // submitted

    const stageOrder = ["lab", "hod", "principal"];
    const currentIdx = currentStage === "completed" ? stageOrder.length : stageOrder.indexOf(currentStage);
    const myIdx = stageOrder.indexOf(key);

    // Look at timeline for explicit reject
    const rejected = timeline.find((t) => t.role === key && t.action === "rejected");
    if (rejected) return "rejected";
    const approved = timeline.find((t) => t.role === key && t.action === "approved");
    if (approved) return "approved";

    if (status === "rejected" && myIdx === currentIdx) return "rejected";
    if (currentStage === "completed") return "approved";
    if (myIdx < currentIdx) return "approved";
    if (myIdx === currentIdx) return "pending";
    return "idle";
  };

  const colorMap = {
    approved: { bg: "bg-emerald-500/15", border: "border-emerald-500/40", text: "text-emerald-400", chip: "bg-emerald-500", icon: CheckCircle2, label: "Approved" },
    pending:  { bg: "bg-amber-500/15", border: "border-amber-500/40", text: "text-amber-400", chip: "bg-amber-500", icon: Clock, label: "Pending" },
    rejected: { bg: "bg-red-500/15", border: "border-red-500/40", text: "text-red-400", chip: "bg-red-500", icon: XCircle, label: "Rejected" },
    idle:     { bg: "bg-nexus-panel", border: "border-nexus-border", text: "text-nexus-muted", chip: "bg-nexus-border", icon: Clock, label: "Awaiting" },
  };

  return (
    <div className="nx-card p-6">
      <div className="flex items-center justify-between mb-6">
        <div>
          <h3 className="font-semibold text-lg">Live Status Heatmap</h3>
          <p className="text-xs text-nexus-muted mt-0.5">Real-time pipeline of your clearance request</p>
        </div>
        <span className={`nx-badge ${
          status === "approved" ? "bg-emerald-500/15 text-emerald-400" :
          status === "rejected" ? "bg-red-500/15 text-red-400" :
          status === "blocked" ? "bg-red-500/15 text-red-400" :
          "bg-amber-500/15 text-amber-400"
        }`}>
          {status?.toUpperCase()}
        </span>
      </div>

      <div className="grid grid-cols-2 md:grid-cols-4 gap-3 relative">
        {STAGES.map((s, i) => {
          const state = stageState(s.key);
          const c = colorMap[state];
          const Icon = c.icon;
          const StageIcon = s.icon;
          return (
            <div key={s.key} className={`relative ${c.bg} ${c.border} border rounded-xl p-4 transition`}>
              <div className="flex items-center justify-between mb-3">
                <StageIcon className={`w-5 h-5 ${c.text}`} />
                <span className={`w-2.5 h-2.5 rounded-full ${c.chip} ${state === "pending" ? "animate-pulse" : ""}`} />
              </div>
              <div className="font-semibold text-white">{s.label}</div>
              <div className={`text-xs mt-1 flex items-center gap-1 ${c.text}`}>
                <Icon size={12} /> {c.label}
              </div>
              {i < STAGES.length - 1 && (
                <div className="hidden md:block absolute top-1/2 -right-1.5 w-3 h-0.5 bg-nexus-border" />
              )}
            </div>
          );
        })}
      </div>

      {timeline?.length > 0 && (
        <div className="mt-6 border-t border-nexus-border pt-4">
          <div className="text-xs uppercase tracking-wider text-nexus-muted mb-2">Activity</div>
          <ul className="space-y-2 max-h-40 overflow-auto">
            {timeline.slice().reverse().map((t, i) => (
              <li key={i} className="text-sm flex items-start gap-2">
                <span className={`mt-1 w-1.5 h-1.5 rounded-full ${t.action === "approved" ? "bg-emerald-400" : t.action === "rejected" ? "bg-red-400" : "bg-amber-400"}`} />
                <div>
                  <span className="capitalize font-medium">{t.role}</span>{" "}
                  <span className="text-nexus-muted">{t.action}</span>
                  {t.comment && <span className="text-nexus-muted"> — “{t.comment}”</span>}
                  <div className="text-xs text-nexus-muted">{new Date(t.date).toLocaleString()}</div>
                </div>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  );
}
