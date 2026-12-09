import { useRef, useState } from "react";
import { Upload, FileCheck2, Loader2 } from "lucide-react";

const ANALYSIS_LABEL = {
  pending: "Analysis pending",
  completed: "AI check complete",
  unreadable: "No readable text found",
  failed: "Analysis failed",
};

export default function DocumentUpload({ type, label, onUpload, uploaded, analysis, onReanalyze }) {
  const inputRef = useRef();
  const [drag, setDrag] = useState(false);
  const [busy, setBusy] = useState(false);

  const handleFile = async (file) => {
    if (!file) return;
    setBusy(true);
    try {
      await onUpload(file, type);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div
      onDragOver={(e) => { e.preventDefault(); setDrag(true); }}
      onDragLeave={() => setDrag(false)}
      onDrop={(e) => {
        e.preventDefault();
        setDrag(false);
        handleFile(e.dataTransfer.files?.[0]);
      }}
      onClick={() => inputRef.current?.click()}
      className={`cursor-pointer rounded-xl border-2 border-dashed p-5 text-center transition ${
        uploaded ? "border-emerald-500/50 bg-emerald-500/5" :
        drag ? "border-nexus-accent bg-nexus-accent/10" : "border-nexus-border bg-nexus-panel hover:border-nexus-accent/60"
      }`}
    >
      <input
        ref={inputRef}
        type="file"
        accept=".pdf,.jpg,.jpeg,.png"
        className="hidden"
        onChange={(e) => handleFile(e.target.files?.[0])}
      />
      <div className="flex flex-col items-center gap-2">
        {busy ? <Loader2 className="w-7 h-7 text-nexus-accent animate-spin" /> :
          uploaded ? <FileCheck2 className="w-7 h-7 text-emerald-400" /> :
          <Upload className="w-7 h-7 text-nexus-muted" />}
        <div className="font-medium">{label}</div>
        <div className="text-xs text-nexus-muted">
          {uploaded ? "Uploaded ✓ Click to replace" : "Drag & drop, or click to choose"}
        </div>
        {uploaded && analysis?.status && (
          <div className={`text-[11px] ${analysis.status === "failed" ? "text-red-400" : analysis.status === "completed" ? "text-emerald-400" : "text-amber-400"}`}>
            {ANALYSIS_LABEL[analysis.status] || analysis.status}
          </div>
        )}
        {uploaded && analysis?.status === "failed" && onReanalyze && (
          <button
            type="button"
            className="nx-btn-ghost text-xs"
            onClick={(e) => { e.stopPropagation(); onReanalyze(type); }}
          >
            Retry analysis
          </button>
        )}
        <div className="text-[10px] text-nexus-muted mt-1">PDF / JPG / PNG · max 5MB</div>
      </div>
    </div>
  );
}
