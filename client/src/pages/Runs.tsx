import { useState } from "react";
import { useLocation } from "wouter";
import { Download, RotateCcw, Trash2 } from "lucide-react";
import { toast } from "sonner";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { useRuns } from "@/hooks/useRuns";
import { api, ApiError, fmt } from "@/lib/api";
import type { Run } from "@/types";

function reRun(run: Run, navigate: (to: string) => void) {
  sessionStorage.setItem("pulseforge_prefill", JSON.stringify({
    url: run.request.url, method: run.request.method,
    users: run.request.users, duration: run.request.durationSeconds,
    pattern: run.request.pattern, thinkMs: run.request.thinkTimeMs,
  }));
  navigate("/configure");
}

export default function Runs() {
  const { runs, refresh } = useRuns();
  const [, navigate] = useLocation();
  const [deleting, setDeleting] = useState<string | null>(null);

  async function del(run: Run) {
    if (!window.confirm(`Delete run "${run.request.name}"? This cannot be undone.`)) return;
    setDeleting(run.id);
    try {
      await api.deleteRun(run.id);
      toast.success("Run deleted");
      refresh();
    } catch (e) {
      toast.error("Could not delete", { description: e instanceof ApiError ? e.message : "Unknown error" });
    } finally {
      setDeleting(null);
    }
  }

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN HISTORY</div>
            <h1>Recorded load tests</h1>
            <p className="lede">Click any row to open its live chart or replay.</p>
          </div>
        </div>

        <section className="panel table-panel seven">
          <div className="table-head">
            <span>Run</span>
            <span>Target</span>
            <span>Pattern</span>
            <span>VUs</span>
            <span>p95</span>
            <span>Status</span>
            <span>Actions</span>
          </div>
          {runs.length ? runs.map(r => (
            <div
              className="table-row"
              key={r.id}
              style={{ cursor: "pointer" }}
              onClick={() => navigate(`/runs/${r.id}`)}
            >
              <span>
                <strong>
                  {r.isBaseline && (
                    <span title="Baseline" style={{ color: "#F2B84B", marginRight: 5, fontSize: 11 }}>★</span>
                  )}
                  {r.request.name}
                </strong>
                <small>{r.id}</small>
              </span>
              <span className="mono" style={{ fontSize: 11 }}>{r.resolvedUrl ?? r.request.url}</span>
              <span className="mono">{r.request.stepPlan ? "step" : r.request.pattern.toLowerCase().replace("_", "-")}</span>
              <span className="mono">{r.request.users}</span>
              <span className="mono">{fmt(r.metrics.p95Ms, " ms")}</span>
              <span>
                <Status tone={r.status === "COMPLETED" ? "green" : r.status === "FAILED" || r.status === "CANCELLED" ? "red" : "amber"}>
                  {r.status.toLowerCase()}
                </Status>
                {r.verdict && (
                  <span style={{ marginLeft: 4, display: "inline-block" }} onClick={e => { e.stopPropagation(); navigate(`/runs/${r.id}/report`); }} title="View report">
                    <Status tone={r.verdict === "PASS" ? "green" : r.verdict === "FAIL" ? "red" : "amber"}>
                      {r.verdict}
                    </Status>
                  </span>
                )}
                {r.status !== "RUNNING" && !r.samplesComplete && r.metrics.requestCount > 0 && (
                  <small style={{ display: "block", color: "#F2B84B", marginTop: 2 }}>incomplete data</small>
                )}
                {r.failureReason && (
                  <small style={{ display: "block", color: "#78818b", marginTop: 2 }}>{r.failureReason}</small>
                )}
              </span>
              {/* Stop propagation so button clicks don't navigate */}
              <span onClick={e => e.stopPropagation()} style={{ display: "flex", gap: 6, alignItems: "center" }}>
                <button className="text-link" title="Re-run" onClick={() => reRun(r, navigate)}>
                  <RotateCcw size={13} />
                </button>
                {r.status !== "RUNNING" && (
                  <a href={api.samplesUrl(r.id)} download onClick={e => e.stopPropagation()} title="Download CSV">
                    <Download size={13} style={{ color: "#78818b" }} />
                  </a>
                )}
                <button
                  className="text-link"
                  title="Delete"
                  disabled={deleting === r.id || r.status === "RUNNING"}
                  onClick={() => del(r)}
                  style={{ color: "#e05252" }}
                >
                  <Trash2 size={13} />
                </button>
              </span>
            </div>
          )) : (
            <div className="no-data">No data available<span>Start a confirmed test to create a real run.</span></div>
          )}
        </section>
      </div>
    </Layout>
  );
}
