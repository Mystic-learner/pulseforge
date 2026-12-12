import { useLocation } from "wouter";
import { RotateCcw } from "lucide-react";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { useRuns } from "@/hooks/useRuns";
import { fmt } from "@/lib/api";
import type { Run } from "@/types";

function reRun(run: Run, navigate: (to: string) => void) {
  sessionStorage.setItem("pulseforge_prefill", JSON.stringify({
    url:      run.request.url,
    method:   run.request.method,
    users:    run.request.users,
    duration: run.request.durationSeconds,
    pattern:  run.request.pattern,
    thinkMs:  run.request.thinkTimeMs,
  }));
  navigate("/configure");
}

export default function Runs() {
  const { runs } = useRuns();
  const [, navigate] = useLocation();

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN HISTORY</div>
            <h1>Recorded load tests</h1>
            <p className="lede">Every row is sourced from the run lifecycle API.</p>
          </div>
        </div>

        <section className="panel table-panel">
          <div className="table-head">
            <span>Run</span>
            <span>Target</span>
            <span>Pattern</span>
            <span>VUs</span>
            <span>p95 latency</span>
            <span>Status</span>
            <span></span>
          </div>
          {runs.length ? runs.map(r => (
            <div className="table-row" key={r.id}>
              <span>
                <strong>{r.request.name}</strong>
                <small>{r.id}</small>
              </span>
              <span className="mono" style={{ fontSize: 11 }}>
                {r.resolvedUrl ?? r.request.url}
              </span>
              <span className="mono">{r.request.pattern.toLowerCase().replace("_", "-")}</span>
              <span className="mono">{r.request.users}</span>
              <span className="mono">{fmt(r.metrics.p95Ms, " ms")}</span>
              <span>
                <Status tone={r.status === "COMPLETED" ? "green" : r.status === "FAILED" ? "red" : "amber"}>
                  {r.status.toLowerCase()}
                </Status>
                {r.failureReason && (
                  <small style={{ display: "block", color: "#78818b", marginTop: 2 }}>{r.failureReason}</small>
                )}
              </span>
              <span>
                <button
                  className="text-link"
                  title="Re-run with same settings"
                  onClick={() => reRun(r, navigate)}
                  style={{ display: "flex", alignItems: "center", gap: 4 }}
                >
                  <RotateCcw size={13} /> Re-run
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
