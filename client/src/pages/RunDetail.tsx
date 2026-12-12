import { useEffect, useMemo, useState } from "react";
import { useParams, useLocation } from "wouter";
import { Download, Square } from "lucide-react";
import {
  ComposedChart, Line, Bar, XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, Area, AreaChart, Legend,
} from "recharts";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { Metric } from "@/components/Metric";
import { api, ApiError, fmt } from "@/lib/api";
import { useEventSource } from "@/hooks/useEventSource";
import type { Run, Sample } from "@/types";

function ConnectionBadge({ live, state }: { live: boolean; state: string }) {
  if (!live) return <Status tone="blue">RECORDED</Status>;
  if (state === "reconnecting") return <Status tone="amber">RECONNECTING</Status>;
  if (state === "ended") return <Status tone="amber">ENDED</Status>;
  return (
    <Status tone="green">
      <span className="pulse-indicator" style={{ display: "inline-flex", gap: 2, marginRight: 4 }}>
        <span /><span /><span />
      </span>
      LIVE
    </Status>
  );
}

function usePaddedSamples(samples: Sample[]) {
  return useMemo(() => {
    if (!samples.length) return [];
    const maxSec = Math.max(...samples.map(s => s.second));
    const bySecond = new Map(samples.map(s => [s.second, s]));
    return Array.from({ length: maxSec + 1 }, (_, i) =>
      bySecond.get(i) ?? { second: i, activeUsers: 0, requests: null, errors: null, p95: null, throughput: null, p50: null, p99: null, avg: null, max: null, errors4xx: 0, errors5xx: 0, errorsNetwork: 0, cumulative: null }
    );
  }, [samples]);
}

function RunChart({ samples }: { samples: Sample[] }) {
  const data = usePaddedSamples(samples);
  if (!data.length) return <div className="no-data">No data yet<span>Samples appear as requests complete.</span></div>;
  return (
    <ResponsiveContainer width="100%" height={260}>
      <ComposedChart data={data} isAnimationActive={false}>
        <CartesianGrid stroke="#293039" strokeDasharray="2 5" vertical={false} />
        <XAxis dataKey="second" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false} />
        <YAxis yAxisId="lat" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false} label={{ value: "ms", angle: -90, position: "insideLeft", fill: "#78818b", fontSize: 11 }} />
        <YAxis yAxisId="rps" orientation="right" tick={{ fill: "#75A9C9", fontSize: 11 }} axisLine={false} tickLine={false} />
        <Tooltip
          isAnimationActive={false}
          contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }}
          formatter={(val: number, name: string) => [name === "p95" ? `${val} ms` : `${val} req`, name === "p95" ? "p95 latency" : "req/s"]}
          labelFormatter={(idx: number) => { const s = data[idx]; return `second ${idx} · ${s?.requests ?? 0} requests`; }}
        />
        <Legend wrapperStyle={{ fontSize: 12, color: "#78818b" }} />
        <Line yAxisId="lat" type="monotone" dataKey="p95" stroke="#F2B84B" strokeWidth={2} dot={false} isAnimationActive={false} name="p95" connectNulls={false} />
        <Bar  yAxisId="rps" dataKey="requests" fill="#75A9C9" opacity={0.5} isAnimationActive={false} name="req/s" />
      </ComposedChart>
    </ResponsiveContainer>
  );
}

export default function RunDetail() {
  const { id } = useParams<{ id: string }>();
  const [, navigate] = useLocation();
  const [run, setRun] = useState<Run | null>(null);
  const [historicSamples, setHistoricSamples] = useState<Sample[]>([]);
  const [elapsed, setElapsed] = useState(0);
  const [stopping, setStopping] = useState(false);

  useEffect(() => {
    if (!id) return;
    api.getRun(id).then(setRun).catch(() => navigate("/runs"));
  }, [id]);

  const isLive = run?.status === "RUNNING";

  // SSE for live runs
  const { samples: liveSamples, connectionState, runStatus, failureReason } = useEventSource(
    isLive ? api.eventsUrl(id!) : null
  );

  // DB fetch for finished runs
  useEffect(() => {
    if (!id || isLive || run === null) return;
    if (run.status === "QUEUED") return;
    api.getSamples(id)
      .then(r => setHistoricSamples(r.samples))
      .catch(() => {});
  }, [id, isLive, run?.status]);

  // Reload run metadata when SSE says it's done
  useEffect(() => {
    if (runStatus && runStatus !== "RUNNING" && id) {
      api.getRun(id).then(setRun).catch(() => {});
    }
  }, [runStatus]);

  // Progress bar
  useEffect(() => {
    if (!run?.startedAt || !isLive) return;
    const start = new Date(run.startedAt).getTime();
    const timer = setInterval(() => setElapsed(Math.floor((Date.now() - start) / 1000)), 1000);
    return () => clearInterval(timer);
  }, [run?.startedAt, isLive]);

  async function stop() {
    if (!id) return;
    setStopping(true);
    try {
      await api.stopRun(id);
      toast.success("Stop requested");
    } catch (e) {
      toast.error("Could not stop", { description: e instanceof ApiError ? e.message : "Unknown error" });
      setStopping(false);
    }
  }

  const samples  = isLive ? liveSamples : historicSamples;
  const duration = run?.request.durationSeconds ?? 0;
  const progress = duration > 0 ? Math.min(100, (elapsed / duration) * 100) : 0;

  // Stat cards: cumulative from last live sample; final metrics for finished
  const lastSample = samples[samples.length - 1];
  const cum = lastSample?.cumulative;
  const liveRequests   = isLive && cum ? String(cum.totalRequests) : (run?.metrics.requestCount ? fmt(run.metrics.requestCount) : "No data available");
  const liveSuccessRt  = isLive && cum && cum.totalRequests > 0
    ? `${(((cum.totalRequests - cum.totalErrors) / cum.totalRequests) * 100).toFixed(1)}%`
    : (run?.metrics.errorRate != null ? `${((1 - run.metrics.errorRate) * 100).toFixed(1)}%` : "No data available");
  const liveP95        = isLive && cum?.p95 != null ? `${cum.p95.toFixed(0)} ms` : fmt(run?.metrics.p95Ms, " ms");
  const liveThroughput = lastSample ? `${lastSample.throughput} req/s` : fmt(run?.metrics.throughput, " req/s");

  const displayStatus = runStatus ?? run?.status;
  const statusTone = displayStatus === "COMPLETED" ? "green" : displayStatus === "FAILED" || displayStatus === "CANCELLED" ? "red" : "amber";

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN DETAIL</div>
            <h1>{run?.request.name ?? id}</h1>
            <p className="lede">{run ? `${run.request.users} VUs · ${run.request.durationSeconds}s · ${run.request.pattern.toLowerCase().replace("_", "-")}` : "Loading…"}</p>
          </div>
          <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
            <ConnectionBadge live={isLive} state={connectionState} />
            {displayStatus && displayStatus !== "RUNNING" && <Status tone={statusTone}>{displayStatus.toLowerCase()}</Status>}
            {!isLive && id && (
              <a href={api.samplesUrl(id)} download>
                <Button className="ghost-button" style={{ display: "flex", alignItems: "center", gap: 6 }}>
                  <Download size={13} /> CSV
                </Button>
              </a>
            )}
            {isLive && (
              <Button className="ghost-button" disabled={stopping} onClick={stop} style={{ display: "flex", alignItems: "center", gap: 6 }}>
                <Square size={13} fill="currentColor" /> {stopping ? "Stopping…" : "Stop"}
              </Button>
            )}
          </div>
        </div>

        {(failureReason ?? run?.failureReason) && (
          <div className="guardrail" style={{ marginBottom: "1rem" }}>
            <strong>{displayStatus === "CANCELLED" ? "Cancelled" : "Failed"}</strong>
            <span>{failureReason ?? run?.failureReason}</span>
          </div>
        )}

        {!isLive && run && !run.samplesComplete && samples.length > 0 && (
          <div className="guardrail" style={{ marginBottom: "1rem", borderColor: "#F2B84B" }}>
            <strong>Chart data incomplete</strong>
            <span>The server stopped mid-run. Saved samples are shown; some seconds may be missing.</span>
          </div>
        )}

        {isLive && duration > 0 && (
          <div style={{ background: "#1d2228", borderRadius: 4, height: 6, margin: "0 0 1.5rem", overflow: "hidden" }}>
            <div style={{ height: "100%", background: "#F2B84B", width: `${progress}%`, transition: "width 1s linear" }} />
          </div>
        )}

        <div className="metrics-grid">
          <Metric label="Total requests"  value={liveRequests}   note="cumulative" />
          <Metric label="Success rate"    value={liveSuccessRt}  note="2xx only"   accent="metric-green" />
          <Metric label="p95 latency"     value={liveP95}        note="cumulative" accent="metric-amber" />
          <Metric label="Throughput"      value={liveThroughput} note="last second" />
        </div>

        <section className="panel chart-panel" style={{ marginTop: "1.5rem" }}>
          <div className="panel-head">
            <div>
              <p className="eyebrow">OBSERVED TELEMETRY</p>
              <p className="muted">p95 latency (ms) and requests per second — one point per second</p>
            </div>
          </div>
          <RunChart samples={samples} />
        </section>

        <div className="dashboard-grid" style={{ marginTop: "1rem" }}>
          <section className="panel chart-panel">
            <div className="panel-head"><div><p className="eyebrow">ACTIVE USERS</p><p className="muted">Crowd shape</p></div></div>
            {samples.length ? (
              <ResponsiveContainer width="100%" height={120}>
                <AreaChart data={samples} isAnimationActive={false}>
                  <XAxis dataKey="second" tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false} />
                  <YAxis tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false} />
                  <Tooltip isAnimationActive={false} contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }} />
                  <Area type="stepAfter" dataKey="activeUsers" stroke="#75A9C9" fill="#75A9C922" strokeWidth={2} dot={false} isAnimationActive={false} />
                </AreaChart>
              </ResponsiveContainer>
            ) : <div className="no-data compact">No data yet</div>}
          </section>

          <section className="panel chart-panel">
            <div className="panel-head"><div><p className="eyebrow">ERRORS PER SECOND</p><p className="muted">Non-2xx and transport failures</p></div></div>
            {samples.length ? (
              <ResponsiveContainer width="100%" height={120}>
                <ComposedChart data={samples} isAnimationActive={false}>
                  <XAxis dataKey="second" tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false} />
                  <YAxis tick={{ fill: "#e05252", fontSize: 10 }} axisLine={false} tickLine={false} />
                  <Tooltip isAnimationActive={false} contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }} />
                  <Bar dataKey="errors" fill="#e05252" opacity={0.8} isAnimationActive={false} />
                </ComposedChart>
              </ResponsiveContainer>
            ) : <div className="no-data compact">No data yet</div>}
          </section>
        </div>

        <div style={{ marginTop: "1.5rem", display: "flex", gap: 12 }}>
          <button className="text-link" onClick={() => navigate("/runs")}>← Run history</button>
          {displayStatus && displayStatus !== "RUNNING" && (
            <button className="text-link" onClick={() => navigate("/report")}>View full report →</button>
          )}
        </div>
      </div>
    </Layout>
  );
}
