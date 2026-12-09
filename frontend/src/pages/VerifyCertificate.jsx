import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { certificateApi } from "../services/api.js";
import { CheckCircle2, XCircle, Loader2, Activity } from "lucide-react";

export default function VerifyCertificate() {
  const { id } = useParams();
  const [state, setState] = useState({ loading: true, valid: false, data: null, error: null });

  useEffect(() => {
    certificateApi.verify(id)
      .then((r) => setState({ loading: false, valid: r.data?.valid === true, data: r.data, error: r.data?.valid ? null : "Certificate not valid" }))
      .catch((e) => setState({ loading: false, valid: false, data: null, error: e.response?.data?.message || "Not found" }));
  }, [id]);

  return (
    <div className="min-h-screen flex items-center justify-center p-4">
      <div className="nx-card max-w-lg w-full p-8 text-center">
        <div className="w-12 h-12 mx-auto rounded-xl bg-gradient-to-br from-nexus-accent to-nexus-accent2 flex items-center justify-center mb-4 shadow-glow">
          <Activity className="w-6 h-6 text-white" />
        </div>
        <h1 className="text-xl font-bold">Certificate Verification</h1>
        <p className="text-xs text-nexus-muted mb-6">NEXUS · Authenticity check</p>

        {state.loading ? (
          <div className="flex flex-col items-center gap-2 py-6">
            <Loader2 className="w-7 h-7 animate-spin text-nexus-accent" />
            <span className="text-nexus-muted text-sm">Verifying…</span>
          </div>
        ) : state.valid ? (
          <div className="py-6">
            <CheckCircle2 className="w-14 h-14 text-emerald-400 mx-auto" />
            <div className="mt-3 text-emerald-300 font-semibold">Certificate is genuine</div>
            <div className="mt-4 text-left bg-nexus-panel border border-nexus-border rounded-lg p-4 text-sm space-y-1">
              {state.data?.studentName && <div><span className="text-nexus-muted">Student:</span> {state.data.studentName}</div>}
              {state.data?.email && <div><span className="text-nexus-muted">Email:</span> {state.data.email}</div>}
              {state.data?.status && <div><span className="text-nexus-muted">Status:</span> {state.data.status}</div>}
              {state.data?.approvedAt && <div><span className="text-nexus-muted">Approved:</span> {new Date(state.data.approvedAt).toLocaleDateString()}</div>}
              {state.data?.issuedBy && <div><span className="text-nexus-muted">Issued by:</span> {state.data.issuedBy}</div>}
              <div><span className="text-nexus-muted">Application ID:</span> {id}</div>
            </div>
          </div>
        ) : (
          <div className="py-6">
            <XCircle className="w-14 h-14 text-red-400 mx-auto" />
            <div className="mt-3 text-red-300 font-semibold">Verification failed</div>
            <div className="text-sm text-nexus-muted mt-1">{state.error}</div>
          </div>
        )}
      </div>
    </div>
  );
}
