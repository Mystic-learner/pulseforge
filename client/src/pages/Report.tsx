import { useEffect, useState } from "react";
import { Sparkles } from "lucide-react";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { useRuns } from "@/hooks/useRuns";
import { api, fmt } from "@/lib/api";
import { EMPTY_METRICS } from "@/types";
import type { Analysis } from "@/types";

export default function Report() {
  const { runs } = useRuns();
  const run = runs[0] ?? null;
  const m = run?.metrics ?? EMPTY_METRICS;
  const [analysis, setAnalysis] = useState<Analysis | null>(null);

  useEffect(() => {
    if (!run) return;
    api.getAnalysis(run.id).then(setAnalysis).catch(() => setAnalysis(null));
  }, [run?.id]);

  return (
    <Layout>
      <div className="page report-page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> PERFORMANCE REPORT</div>
            <h1>{run ? run.request.name : "No data available"}</h1>
            <p className="lede">
              Each user sends the next request immediately after the previous one finishes (or after the think time).
              A request counts as success only for a 2xx status.
            </p>
          </div>
        </div>

        <div className="report-hero">
          <div>
            <Status tone={run?.status === "COMPLETED" ? "green" : run?.status === "FAILED" ? "red" : "amber"}>
              {run ? run.status.toLowerCase() : "no data"}
            </Status>
            <h2>{run ? "Measured run evidence" : "No data available"}</h2>
            <p>{run
              ? `${fmt(m.requestCount)} requests observed, ${fmt(m.errorCount)} errors, real response timing.`
              : "Run a test to generate a report from actual responses."
            }</p>
            {run?.failureReason && <p style={{ color: "#e05252", marginTop: "0.5rem" }}>{run.failureReason}</p>}
          </div>
        </div>

        <div className="report-grid">
          <section className="panel">
            <div className="panel-head">
              <div>
                <p className="eyebrow">OBSERVED RESULTS</p>
                <h2>Configuration & metrics</h2>
              </div>
            </div>
            <div className="summary-table">
              {([
                ["Requested target",  run?.request.url],
                ["Resolved target",   run?.resolvedUrl ?? "—"],
                ["Method",            run?.request.method],
                ["Pattern",           run?.request.pattern?.toLowerCase().replace("_", "-")],
                ["Users",             run ? String(run.request.users) : null],
                ["Duration",          run ? `${run.request.durationSeconds}s` : null],
                ["Think time",        run ? `${run.request.thinkTimeMs ?? 0} ms` : null],
                ["Requests",          m.requestCount ? fmt(m.requestCount) : null],
                ["Latency",           m.p95Ms !== null ? `avg ${fmt(m.avgLatencyMs, " ms")} · p50 ${fmt(m.p50Ms, " ms")} · p95 ${fmt(m.p95Ms, " ms")} · p99 ${fmt(m.p99Ms, " ms")}` : null],
                ["Throughput",        fmt(m.throughput, " req/s")],
                ["Error rate",        fmt(m.errorRate === null ? null : m.errorRate * 100, "%")],
              ] as [string, string | null | undefined][]).map(([k, v]) => (
                <div key={k}>
                  <span>{k}</span>
                  <strong>{v ?? "No data available"}</strong>
                </div>
              ))}
            </div>
          </section>

          <section className="panel analysis-panel">
            <div className="panel-head">
              <div>
                <p className="eyebrow"><Sparkles size={13} /> AI / RULE ANALYSIS</p>
                <h2>Evidence-only recommendation</h2>
              </div>
            </div>
            {analysis ? (
              <>
                <div className="analysis-callout">
                  <h3>{analysis.diagnosis}</h3>
                  <p>Recommendation only; not a guaranteed diagnosis.</p>
                </div>
                <div className="evidence-list">
                  {analysis.evidence?.length ? analysis.evidence.map(e => (
                    <div key={e}><strong>Evidence</strong><span>{e}</span></div>
                  )) : <div className="no-data compact">No data available</div>}
                </div>
              </>
            ) : (
              <div className="no-data">No data available<span>Analysis begins after a real run exists.</span></div>
            )}
          </section>
        </div>
      </div>
    </Layout>
  );
}
