import { useEffect, useMemo, useState } from "react";
import toast from "react-hot-toast";
import {
  applicationApi, duesApi, paymentApi, certificateApi, errorMessage,
} from "../../services/api.js";
import { useAuth } from "../../context/AuthContext.jsx";
import StatusHeatmap from "../../components/StatusHeatmap.jsx";
import DocumentUpload from "../../components/DocumentUpload.jsx";
import StatCard from "../../components/StatCard.jsx";
import {
  FilePlus2, FileDown, Archive, Wallet, IndianRupee,
  CheckCircle2, ShieldAlert, Loader2, RotateCcw,
} from "lucide-react";

const DOC_TYPES = [
  { type: "id", label: "ID Card" },
  { type: "library", label: "Library Receipt" },
  { type: "lab", label: "Lab Manual" },
];

export default function StudentDashboard() {
  const { user } = useAuth();
  const [app, setApp] = useState(null);
  const [dues, setDues] = useState(null);
  const [loading, setLoading] = useState(true);
  const [creating, setCreating] = useState(false);
  const [paying, setPaying] = useState(false);

  const studentId = user?._id || user?.id;

  const refresh = async () => {
    try {
      const [{ data: apps }, duesRes] = await Promise.all([
        applicationApi.list(),
        studentId ? duesApi.get(studentId).catch(() => ({ data: null })) : Promise.resolve({ data: null }),
      ]);
      // Students receive only their own applications, newest first.
      const list = Array.isArray(apps) ? apps : [];
      setApp(list[0] || null);
      setDues(duesRes?.data || null);
    } catch (e) {
      toast.error(e.response?.data?.message || "Failed to load data");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { refresh(); /* eslint-disable-next-line */ }, []);

  const createApplication = async () => {
    setCreating(true);
    try {
      const { data } = await applicationApi.create();
      toast.success("Application created");
      setApp(data.application);
      refresh();
    } catch (e) {
      toast.error(e.response?.data?.message || "Could not create application");
    } finally {
      setCreating(false);
    }
  };

  const handleUpload = async (file, type) => {
    if (!app?._id) return toast.error("Create an application first");
    const fd = new FormData();
    fd.append("document", file);
    fd.append("type", type);
    try {
      const { data } = await applicationApi.upload(app._id, fd);
      const status = data.application?.documents?.find((d) => d.type === type)?.analysis?.status;
      if (status === "failed") toast.error(`${type.toUpperCase()} uploaded, but analysis failed — retry it`);
      else toast.success(`${type.toUpperCase()} uploaded`);
      refresh();
    } catch (e) {
      toast.error(e.response?.data?.message || "Upload failed");
    }
  };

  const reanalyze = async (type) => {
    try {
      await applicationApi.reanalyze(app._id, type);
      toast.success(`${type.toUpperCase()} re-analysed`);
      refresh();
    } catch (e) {
      toast.error(e.response?.data?.message || "Analysis failed");
    }
  };

  const documentsByType = useMemo(
    () => Object.fromEntries((app?.documents || []).map((d) => [d.type, d])),
    [app]
  );

  const uploadedTypes = useMemo(
    () => new Set((app?.documents || []).map((d) => d.type)),
    [app]
  );

  const totalDue = Number(dues?.libraryDue || 0) + Number(dues?.labDue || 0) + Number(dues?.feesDue || 0);

  const downloadBlob = (blob, filename) => {
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url; a.download = filename; a.click();
    URL.revokeObjectURL(url);
  };

  const downloadCertificate = async () => {
    if (!app?._id) return;
    try {
      const res = await certificateApi.download(app._id);
      downloadBlob(res.data, `certificate-${app._id}.pdf`);
    } catch (e) {
      toast.error(await errorMessage(e, "Certificate not available yet"));
    }
  };

  const downloadZip = async () => {
    if (!app?._id) return;
    try {
      const res = await certificateApi.zip(app._id);
      downloadBlob(res.data, `nexus-locker-${app._id}.zip`);
    } catch (e) {
      toast.error(await errorMessage(e, "ZIP not available"));
    }
  };

  const payNow = async () => {
    if (!totalDue) return toast("Nothing to pay");
    setPaying(true);
    try {
      // The server computes the amount from the outstanding dues.
      const { data } = await paymentApi.createOrder();
      const order = data.order;
      if (data.mock) {
        // Development-only simulated payment (the server refuses this in other profiles).
        toast("Development mode — simulating payment");
        await paymentApi.verify({ mock: true, razorpay_order_id: order.id });
        toast.success("Payment verified (mock)");
        refresh();
        return;
      }
      if (!data.key) {
        toast.error("Payment gateway is not configured");
        return;
      }
      const options = {
        key: data.key,
        amount: order.amount,
        currency: order.currency,
        name: "NEXUS Clearance",
        description: "Pending dues payment",
        order_id: order.id,
        handler: async (response) => {
          try {
            await paymentApi.verify({
              razorpay_order_id: response.razorpay_order_id,
              razorpay_payment_id: response.razorpay_payment_id,
              razorpay_signature: response.razorpay_signature,
            });
            toast.success("Payment verified");
            refresh();
          } catch (err) {
            toast.error(err.response?.data?.message || "Verification failed");
          }
        },
        modal: { ondismiss: () => toast("Payment cancelled") },
        prefill: { name: user?.name, email: user?.email },
        theme: { color: "#5b8def" },
      };
      if (window.Razorpay) {
        new window.Razorpay(options).open();
      } else {
        toast.error("Payment gateway unavailable. Please reload the page and try again.");
      }
    } catch (e) {
      toast.error(e.response?.data?.message || "Payment failed");
    } finally {
      setPaying(false);
    }
  };

  if (loading) {
    return <div className="flex items-center gap-2 text-nexus-muted"><Loader2 className="animate-spin" /> Loading…</div>;
  }

  const certReady = app?.status === "approved" && app?.currentStage === "completed";
  const rejected = app?.status === "rejected";

  return (
    <div className="space-y-6">
      {/* Stats */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
        <StatCard icon={CheckCircle2} label="Application" value={app ? (app.status || "pending").toUpperCase() : "Not started"} />
        <StatCard icon={Wallet} label="Total Dues" value={`₹ ${totalDue}`} accent="from-amber-500 to-orange-500" />
        <StatCard icon={Archive} label="Documents" value={`${uploadedTypes.size} / 3`} accent="from-emerald-500 to-teal-500" />
      </div>

      {!app && (
        <div className="nx-card p-8 text-center">
          <FilePlus2 className="w-10 h-10 mx-auto text-nexus-accent" />
          <h3 className="text-lg font-semibold mt-3">Start your clearance application</h3>
          <p className="text-sm text-nexus-muted mt-1">One application kicks off the entire approval pipeline.</p>
          <button onClick={createApplication} disabled={creating} className="nx-btn-primary mt-5">
            {creating && <Loader2 className="w-4 h-4 animate-spin" />} Create Application
          </button>
        </div>
      )}

      {rejected && (
        <div className="nx-card p-6 flex flex-col md:flex-row md:items-center md:justify-between gap-4">
          <div>
            <h3 className="font-semibold text-lg">Application rejected</h3>
            <p className="text-sm text-nexus-muted">
              {app.timeline?.slice().reverse().find((t) => t.action === "rejected")?.comment || "See the timeline below for the reason."}
            </p>
          </div>
          <button onClick={createApplication} disabled={creating} className="nx-btn-primary">
            {creating ? <Loader2 className="w-4 h-4 animate-spin" /> : <RotateCcw size={16} />} Start New Application
          </button>
        </div>
      )}

      {app && (
        <>
          <StatusHeatmap status={app.status} currentStage={app.currentStage} timeline={app.timeline} />

          <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
            {/* Documents */}
            <div className="nx-card p-6 lg:col-span-2">
              <div className="flex items-center justify-between mb-4">
                <div>
                  <h3 className="font-semibold text-lg">Document Vault</h3>
                  <p className="text-xs text-nexus-muted">Upload required documents (PDF / JPG / PNG)</p>
                </div>
              </div>
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
                {DOC_TYPES.map((d) => (
                  <DocumentUpload
                    key={d.type}
                    type={d.type}
                    label={d.label}
                    uploaded={uploadedTypes.has(d.type)}
                    analysis={documentsByType[d.type]?.analysis}
                    onUpload={handleUpload}
                    onReanalyze={reanalyze}
                  />
                ))}
              </div>

              {app?.aiAnalysis?.summary && (
                <div className="mt-5 p-4 rounded-lg border border-nexus-border bg-nexus-panel">
                  <div className="text-xs uppercase tracking-wider text-nexus-muted mb-1">AI Document Analysis</div>
                  <div className="text-sm">{app.aiAnalysis.summary}</div>
                  {!!app.aiAnalysis.issues?.length && (
                    <ul className="mt-2 text-xs text-amber-400 space-y-1">
                      {app.aiAnalysis.issues.map((it, i) => <li key={i}>• {it}</li>)}
                    </ul>
                  )}
                </div>
              )}
            </div>

            {/* Dues */}
            <div className="nx-card p-6">
              <div className="flex items-center gap-2 mb-1">
                <IndianRupee className="w-5 h-5 text-amber-400" />
                <h3 className="font-semibold text-lg">Pending Dues</h3>
              </div>
              <p className="text-xs text-nexus-muted mb-4">Settle these to proceed</p>

              <div className="space-y-2 text-sm">
                <Row label="Library" value={dues?.libraryDue || 0} />
                <Row label="Lab" value={dues?.labDue || 0} />
                <Row label="Fees" value={dues?.feesDue || 0} />
                <div className="border-t border-nexus-border pt-2 mt-2 flex items-center justify-between font-semibold">
                  <span>Total</span><span>₹ {totalDue}</span>
                </div>
              </div>

              <button
                onClick={payNow}
                disabled={!totalDue || paying || dues?.status === "cleared"}
                className="nx-btn-primary w-full mt-5 justify-center"
              >
                {paying && <Loader2 className="w-4 h-4 animate-spin" />}
                {dues?.status === "cleared" ? "Cleared ✓" : "Pay Now"}
              </button>
              {dues?.status === "cleared" && (
                <div className="mt-3 text-xs text-emerald-400 flex items-center gap-1">
                  <CheckCircle2 size={12} /> All dues cleared
                </div>
              )}
            </div>
          </div>

          {/* Certificate / ZIP */}
          <div className="nx-card p-6">
            <div className="flex flex-col md:flex-row md:items-center md:justify-between gap-4">
              <div>
                <h3 className="font-semibold text-lg">Final Outputs</h3>
                <p className="text-xs text-nexus-muted">Available after Principal's final approval</p>
              </div>
              <div className="flex flex-wrap gap-3">
                <button onClick={downloadCertificate} disabled={!certReady} className="nx-btn-primary">
                  <FileDown size={16} /> Download Certificate
                </button>
                <button onClick={downloadZip} className="nx-btn-ghost">
                  <Archive size={16} /> Download ZIP Locker
                </button>
              </div>
            </div>
            {!certReady && (
              <div className="mt-4 flex items-center gap-2 text-xs text-amber-400">
                <ShieldAlert size={14} /> Certificate unlocks once your application is fully approved.
              </div>
            )}
          </div>
        </>
      )}
    </div>
  );
}

function Row({ label, value }) {
  return (
    <div className="flex items-center justify-between">
      <span className="text-nexus-muted">{label}</span>
      <span>₹ {value}</span>
    </div>
  );
}
