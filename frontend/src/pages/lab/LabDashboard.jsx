import { useRef, useState } from "react";
import toast from "react-hot-toast";
import ReviewTable from "../../components/ReviewTable.jsx";
import { csvApi } from "../../services/api.js";
import { Upload, Loader2, FileSpreadsheet } from "lucide-react";

export default function LabDashboard() {
  const inputRef = useRef();
  const [busy, setBusy] = useState(false);
  const [fileName, setFileName] = useState("");

  const handleCsv = async (file) => {
    if (!file) return;
    setFileName(file.name);
    setBusy(true);
    const fd = new FormData();
    fd.append("file", file);
    try {
      await csvApi.upload(fd);
      toast.success("CSV processed — dues updated");
    } catch (e) {
      toast.error(e.response?.data?.message || "CSV upload failed");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-8">
      <ReviewTable stage="lab" title="Lab Review Console" subtitle="First-stage approval for student clearance applications" />

      <div className="nx-card p-6">
        <div className="flex items-center gap-2 mb-1">
          <FileSpreadsheet className="w-5 h-5 text-nexus-accent" />
          <h3 className="text-lg font-semibold">Bulk Dues Upload (CSV)</h3>
        </div>
        <p className="text-xs text-nexus-muted mb-4">Upload a CSV with student IDs and pending amounts to flag dues automatically.</p>

        <div
          onClick={() => inputRef.current?.click()}
          className="cursor-pointer rounded-xl border-2 border-dashed border-nexus-border p-8 text-center hover:border-nexus-accent/60 transition"
        >
          <input ref={inputRef} type="file" accept=".csv" hidden onChange={(e) => handleCsv(e.target.files?.[0])} />
          {busy ? (
            <div className="flex items-center justify-center gap-2 text-nexus-accent"><Loader2 className="animate-spin" /> Processing…</div>
          ) : (
            <>
              <Upload className="w-8 h-8 mx-auto text-nexus-muted" />
              <div className="font-medium mt-2">{fileName || "Click to choose a CSV file"}</div>
              <div className="text-xs text-nexus-muted mt-1">Format: studentId,libraryDue,labDue,feesDue</div>
            </>
          )}
        </div>
      </div>
    </div>
  );
}
