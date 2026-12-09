import { useEffect, useState } from "react";
import toast from "react-hot-toast";
import { applicationApi, errorMessage } from "../services/api.js";
import { Check, X, Loader2, Eye, MessageSquare, FileText } from "lucide-react";

export default function ReviewTable({ stage, title, subtitle }) {
  const [apps, setApps] = useState([]);
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState(null);
  const [active, setActive] = useState(null);
  const [comment, setComment] = useState("");

  // Opens a private document: fetched with the auth token, shown from a temporary blob URL.
  const openDocument = async (d) => {
    const win = window.open("", "_blank");
    try {
      const { data } = await applicationApi.document(d.url);
      const blobUrl = URL.createObjectURL(data);
      if (win) win.location.href = blobUrl;
      else window.open(blobUrl, "_blank");
      setTimeout(() => URL.revokeObjectURL(blobUrl), 60000);
    } catch (e) {
      if (win) win.close();
      toast.error(await errorMessage(e, "Could not open document"));
    }
  };

  const refresh = async () => {
    try {
      const { data } = await applicationApi.list();
      // Staff receive the pending applications at their own stage.
      const list = Array.isArray(data) ? data : [];
      setApps(list.filter((a) => a.currentStage === stage));
    } catch (e) {
      toast.error("Failed to load applications");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { refresh(); /* eslint-disable-next-line */ }, [stage]);

  const closeAndRefresh = () => {
    setActive(null);
    setComment("");
    refresh();
  };

  const act = async (id, type) => {
    setBusyId(id);
    try {
      if (type === "approve") await applicationApi.approve(id, comment);
      else await applicationApi.reject(id, comment);
      toast.success(`Application ${type}d`);
      closeAndRefresh();
    } catch (e) {
      toast.error(e.response?.data?.message || "Action failed");
      // An approval can end in an automatic rejection (critical AI findings): the
      // application has then left the queue.
      if (e.response?.data?.application) closeAndRefresh();
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-2xl font-bold">{title}</h2>
        <p className="text-sm text-nexus-muted">{subtitle}</p>
      </div>

      <div className="nx-card overflow-hidden">
        <div className="p-5 border-b border-nexus-border flex items-center justify-between">
          <div className="font-semibold">Pending at {stage.toUpperCase()} stage</div>
          <span className="nx-badge bg-amber-500/15 text-amber-400">{apps.length} pending</span>
        </div>

        {loading ? (
          <div className="p-8 flex items-center gap-2 text-nexus-muted"><Loader2 className="animate-spin" /> Loading…</div>
        ) : apps.length === 0 ? (
          <div className="p-10 text-center text-nexus-muted">No applications at this stage.</div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="text-left text-xs uppercase tracking-wider text-nexus-muted bg-nexus-panel/60">
                <tr>
                  <th className="px-5 py-3">Student</th>
                  <th className="px-5 py-3">Email</th>
                  <th className="px-5 py-3">Documents</th>
                  <th className="px-5 py-3">Submitted</th>
                  <th className="px-5 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody>
                {apps.map((a) => (
                  <tr key={a._id} className="border-t border-nexus-border hover:bg-nexus-panel/40">
                    <td className="px-5 py-3 font-medium">{a.studentId?.name || "—"}</td>
                    <td className="px-5 py-3 text-nexus-muted">{a.studentId?.email || "—"}</td>
                    <td className="px-5 py-3">{a.documents?.length || 0} files</td>
                    <td className="px-5 py-3 text-nexus-muted">{new Date(a.createdAt).toLocaleDateString()}</td>
                    <td className="px-5 py-3 text-right">
                      <button onClick={() => setActive(a)} className="nx-btn-ghost text-xs">
                        <Eye size={14} /> Review
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {active && (
        <div className="fixed inset-0 z-50 bg-black/60 backdrop-blur-sm flex items-center justify-center p-4" onClick={() => setActive(null)}>
          <div className="nx-card max-w-2xl w-full p-6" onClick={(e) => e.stopPropagation()}>
            <div className="flex items-start justify-between">
              <div>
                <h3 className="text-lg font-semibold">{active.studentId?.name}</h3>
                <p className="text-xs text-nexus-muted">{active.studentId?.email}</p>
              </div>
              <button onClick={() => setActive(null)} className="text-nexus-muted hover:text-white"><X size={18} /></button>
            </div>

            <div className="mt-4">
              <div className="text-xs uppercase tracking-wider text-nexus-muted mb-2">Documents</div>
              {active.documents?.length ? (
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                  {active.documents.map((d, i) => (
                    <button key={i} type="button" onClick={() => openDocument(d)}
                       className="flex flex-col items-start gap-1 p-3 bg-nexus-panel border border-nexus-border rounded-lg hover:border-nexus-accent text-left">
                      <FileText className="w-5 h-5 text-nexus-accent" />
                      <span className="text-xs uppercase text-nexus-muted">{d.type}</span>
                      <span className="text-sm truncate w-full">{d.name}</span>
                      {d.analysis?.status && (
                        <span className={`text-[11px] ${d.analysis.status === "failed" ? "text-red-400" : d.analysis.status === "completed" ? "text-emerald-400" : "text-amber-400"}`}>
                          AI: {d.analysis.status}
                        </span>
                      )}
                    </button>
                  ))}
                </div>
              ) : (
                <div className="text-sm text-nexus-muted">No documents uploaded.</div>
              )}
            </div>

            {active.aiAnalysis?.summary && (
              <div className="mt-4 p-3 rounded-lg bg-nexus-panel border border-nexus-border text-sm">
                <div className="text-xs uppercase tracking-wider text-nexus-muted mb-1">AI Analysis</div>
                {active.aiAnalysis.summary}
                {!!active.aiAnalysis.issues?.length && (
                  <ul className="mt-2 text-xs text-amber-400 space-y-1">
                    {active.aiAnalysis.issues.map((it, i) => <li key={i}>• {it}</li>)}
                  </ul>
                )}
              </div>
            )}

            <div className="mt-4">
              <label className="text-xs text-nexus-muted flex items-center gap-1"><MessageSquare size={12} /> Comment (optional)</label>
              <textarea className="nx-input mt-1" rows={3} value={comment} onChange={(e) => setComment(e.target.value)} placeholder="Add a note for this decision…" />
            </div>

            <div className="flex justify-end gap-2 mt-5">
              <button disabled={busyId === active._id} onClick={() => act(active._id, "reject")} className="nx-btn-danger">
                {busyId === active._id ? <Loader2 className="w-4 h-4 animate-spin" /> : <X size={16} />} Reject
              </button>
              <button disabled={busyId === active._id} onClick={() => act(active._id, "approve")} className="nx-btn-success">
                {busyId === active._id ? <Loader2 className="w-4 h-4 animate-spin" /> : <Check size={16} />} Approve
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
