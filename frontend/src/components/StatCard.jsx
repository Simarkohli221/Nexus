export default function StatCard({ icon: Icon, label, value, accent = "from-nexus-accent to-nexus-accent2" }) {
  return (
    <div className="nx-card p-5 flex items-center gap-4">
      <div className={`w-12 h-12 rounded-xl bg-gradient-to-br ${accent} flex items-center justify-center shadow-glow`}>
        <Icon className="w-5 h-5 text-white" />
      </div>
      <div className="min-w-0">
        <div className="text-xs text-nexus-muted uppercase tracking-wider">{label}</div>
        <div className="text-xl font-semibold truncate">{value}</div>
      </div>
    </div>
  );
}
