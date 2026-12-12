import { useLocation } from "wouter";
import { History, Play, Sparkles } from "lucide-react";
import { Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis, CartesianGrid } from "recharts";
import { Button } from "@/components/ui/button";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { Metric } from "@/components/Metric";
import { useRuns } from "@/hooks/useRuns";
import { fmt } from "@/lib/api";
import type { Run } from "@/types";
import { EMPTY_METRICS } from "@/types";

function Chart({ run }: { run: Run | null }) {
  const m = run?.metrics ?? EMPTY_METRICS;
  const data = run && m.requestCount
    ? [{ time: "observed", latency: m.p95Ms ?? 0, throughput: m.throughput ?? 0 }]
    : [];
  return (
    <section className="panel chart-panel">
      <div className="panel-head">
        <div>
          <p className="eyebrow">OBSERVED TELEMETRY</p>
          <p className="muted">Captured from completed HTTP responses</p>
        </div>
        {run && <Status tone={run.status === "COMPLETED" ? "green" : run.status === "FAILED" ? "red" : "amber"}>{run.status.toLowerCase()}</Status>}
      </div>
      {data.length ? (
        <ResponsiveContainer width="100%" height={245}>
          <LineChart data={data}>
            <CartesianGrid stroke="#293039" strokeDasharray="2 5" vertical={false} />
            <XAxis dataKey="time" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false} />
            <YAxis tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false} />
            <Tooltip contentStyle={{ background: "#171b20", border: "1px solid #343b43" }} />
            <Line type="monotone" dataKey="latency" stroke="#F2B84B" strokeWidth={3} dot />
            <Line type="monotone" dataKey="throughput" stroke="#75A9C9" strokeWidth={2} dot />
          </LineChart>
        </ResponsiveContainer>
      ) : (
        <div className="no-data">No data available<span>Run a confirmed test to populate this scope.</span></div>
      )}
      <div className="chart-legend">
        <span><i className="legend-amber" />p95 latency (observed)</span>
        <span><i className="legend-blue" />throughput (observed)</span>
      </div>
    </section>
  );
}

export default function Overview() {
  const { runs, apiDown } = useRuns();
  const [, navigate] = useLocation();
  const run = runs[0] ?? null;
  const m = run?.metrics ?? EMPTY_METRICS;

  return (
    <Layout>
      {apiDown && (
        <div className="guardrail" style={{ margin: "1rem 1.5rem 0" }}>
          <strong>API unreachable</strong>
          <span>Cannot connect to the backend on port 8080. Start it with <code>docker compose up</code>.</span>
        </div>
      )}
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> LOAD TEST WORKSPACE</div>
            <h1>Overview</h1>
            <p className="lede">Measure the path from request to response, then turn the signal into a fix.</p>
          </div>
          <Button className="amber-button" onClick={() => navigate("/configure")}>
            <Play size={15} fill="currentColor" /> Start a test
          </Button>
        </div>

        <div className="status-banner">
          <div className="pulse-indicator"><span /><span /><span /></div>
          <div>
            <strong>{run ? `Latest run ${run.status.toLowerCase()}` : "No data available"}</strong>
            <span>{run ? `${run.request.pattern} · ${run.request.users} users · ${run.request.durationSeconds}s` : "No executed load test has been recorded."}</span>
          </div>
          <button className="banner-link" onClick={() => navigate("/runs")}>View runs →</button>
        </div>

        <div className="section-label">
          <span>Current run signal</span>
          <span className="section-line" />
          <span className="mono">{run ? run.id : "NO_RUN"}</span>
        </div>

        <div className="metrics-grid">
          <Metric label="Requests" value={run && m.requestCount ? fmt(m.requestCount) : "No data available"} note={run ? `${fmt(m.successCount)} successful` : "Awaiting observed responses"} />
          <Metric label="Success rate" value={m.requestCount ? fmt((m.successCount / m.requestCount) * 100, "%") : "No data available"} note={m.requestCount ? `${fmt(m.errorCount)} errors` : "Awaiting observed responses"} accent="metric-green" />
          <Metric label="p95 latency" value={fmt(m.p95Ms, " ms")} note={m.p95Ms !== null ? "Observed response percentile" : "Awaiting observed responses"} accent="metric-amber" />
          <Metric label="Throughput" value={fmt(m.throughput, " req/s")} note={m.throughput !== null ? "Observed over request window" : "Awaiting observed responses"} />
        </div>

        <div className="dashboard-grid">
          <Chart run={run} />
          <section className="panel chart-panel">
            <div className="panel-head">
              <div>
                <p className="eyebrow">ERROR OBSERVATIONS</p>
                <p className="muted">Non-2xx responses and transport failures</p>
              </div>
            </div>
            <div className="error-readout">
              <strong>{m.requestCount ? fmt(m.errorCount) : "No data available"}</strong>
              <span>observed errors</span>
              <small>{m.errorRate === null ? "No data available" : `${(m.errorRate * 100).toFixed(2)}% observed error rate`}</small>
            </div>
            {run?.failureReason && (
              <div className="guardrail" style={{ marginTop: "0.75rem" }}>
                <strong>Run failed</strong>
                <span>{run.failureReason}</span>
              </div>
            )}
          </section>
        </div>

        <div className="lower-grid">
          <section className="panel recommendation">
            <div className="panel-head">
              <div>
                <p className="eyebrow"><Sparkles size={13} /> EVIDENCE-BASED ANALYSIS</p>
                <h2>{run ? "Recommendation from observed data" : "No data available"}</h2>
              </div>
              <Status tone="blue">recommendation</Status>
            </div>
            <p>{run ? "Open the report to inspect evidence tied directly to this run." : "The analysis engine waits for actual collected metrics and will not infer missing values."}</p>
            <button className="text-link" onClick={() => navigate("/report")}>Read analysis →</button>
          </section>

          <section className="panel recent-runs">
            <div className="panel-head">
              <div>
                <p className="eyebrow"><History size={13} /> RECENT RUNS</p>
                <h2>Run history</h2>
              </div>
            </div>
            {runs.length ? runs.slice(0, 4).map(r => (
              <div className="run-row" key={r.id}>
                <div className="run-type">
                  <span className={`run-dot ${r.status === "FAILED" ? "red" : ""}`} />
                  <div>
                    <strong>{r.request.name}</strong>
                    <span>{r.request.pattern} · {r.status.toLowerCase()}</span>
                  </div>
                </div>
                <span className="mono">{fmt(r.metrics.p95Ms, " ms")}</span>
                <Status tone={r.status === "COMPLETED" ? "green" : r.status === "FAILED" ? "red" : "amber"}>{r.status.toLowerCase()}</Status>
              </div>
            )) : (
              <div className="no-data compact">No data available<span>Completed and queued runs will appear here.</span></div>
            )}
          </section>
        </div>
      </div>
    </Layout>
  );
}
