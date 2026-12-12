import { useEffect, useMemo, useState } from "react";
import { useParams, useLocation } from "wouter";
import { Download, Square } from "lucide-react";
import {
  ComposedChart, Line, Bar, BarChart, Cell, XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, Area, AreaChart, Legend,
} from "recharts";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { Metric } from "@/components/Metric";
import { api, ApiError, fmt } from "@/lib/api";
import { useEventSource } from "@/hooks/useEventSource";
import type { Run, Sample, RunStepResult, StepPlan } from "@/types";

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
      bySecond.get(i) ?? {
        second: i, activeUsers: 0, requests: null, errors: null,
        p95: null, throughput: null, p50: null, p99: null, avg: null, max: null,
        errors4xx: 0, errors5xx: 0, errorsNetwork: 0, cumulative: null,
      }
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
        <YAxis yAxisId="lat" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false}
          label={{ value: "ms", angle: -90, position: "insideLeft", fill: "#78818b", fontSize: 11 }} />
        <YAxis yAxisId="rps" orientation="right" tick={{ fill: "#75A9C9", fontSize: 11 }} axisLine={false} tickLine={false} />
        <Tooltip isAnimationActive={false}
          contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }}
          formatter={(val: number, name: string) => [name === "p95" ? `${val} ms` : `${val} req`, name === "p95" ? "p95 latency" : "req/s"]}
          labelFormatter={(idx: number) => { const s = data[idx]; return `second ${idx} · ${s?.requests ?? 0} requests`; }} />
        <Legend wrapperStyle={{ fontSize: 12, color: "#78818b" }} />
        <Line yAxisId="lat" type="monotone" dataKey="p95" stroke="#F2B84B" strokeWidth={2} dot={false} isAnimationActive={false} name="p95" connectNulls={false} />
        <Bar  yAxisId="rps" dataKey="requests" fill="#75A9C9" opacity={0.5} isAnimationActive={false} name="req/s" />
      </ComposedChart>
    </ResponsiveContainer>
  );
}

// ── staircase helpers ────────────────────────────────────────────────────────

const VERDICT_COLOR: Record<string, string> = {
  PASS:    "#4ade80",
  FAIL:    "#e05252",
  NO_DATA: "#F2B84B",
  PENDING: "#343b43",
};

function stepCount(plan: StepPlan): number {
  if (plan.startUsers >= plan.maxUsers) return 1;
  return 1 + Math.ceil((plan.maxUsers - plan.startUsers) / plan.stepUsers);
}
function usersAtStep(plan: StepPlan, i: number): number {
  return Math.min(plan.startUsers + i * plan.stepUsers, plan.maxUsers);
}

// ── component ────────────────────────────────────────────────────────────────

export default function RunDetail() {
  const { id } = useParams<{ id: string }>();
  const [, navigate] = useLocation();
  const [run, setRun] = useState<Run | null>(null);
  const [historicSamples, setHistoricSamples] = useState<Sample[]>([]);
  const [historicSteps, setHistoricSteps]     = useState<RunStepResult[]>([]);
  const [elapsed, setElapsed] = useState(0);
  const [stopping, setStopping] = useState(false);

  useEffect(() => {
    if (!id) return;
    api.getRun(id).then(setRun).catch(() => navigate("/runs"));
  }, [id]);

  const isLive   = run?.status === "RUNNING";
  const isStepRun = !!run?.request.stepPlan;

  const { samples: liveSamples, steps: liveSteps, connectionState, runStatus, failureReason } = useEventSource(
    isLive ? api.eventsUrl(id!) : null
  );

  // DB fetch for finished runs
  useEffect(() => {
    if (!id || isLive || run === null) return;
    if (run.status === "QUEUED") return;
    api.getSamples(id).then(r => setHistoricSamples(r.samples)).catch(() => {});
    if (run.request.stepPlan) {
      api.getSteps(id).then(r => setHistoricSteps(r.steps)).catch(() => {});
    }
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
  const steps    = isLive ? liveSteps   : historicSteps;
  const duration = run?.request.durationSeconds ?? 0;
  const progress = duration > 0 ? Math.min(100, (elapsed / duration) * 100) : 0;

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

  // ── staircase data ────────────────────────────────────────────────────────
  const plan = run?.request.stepPlan ?? null;
  const nSteps   = plan ? stepCount(plan) : 0;
  const stairData = useMemo(() => {
    if (!plan) return [];
    return Array.from({ length: nSteps }, (_, i) => {
      const users  = usersAtStep(plan, i);
      const result = steps.find(s => s.stepIndex === i);
      return {
        stepIndex: i,
        users,
        verdict:   result?.verdict ?? "PENDING",
        p95Ms:     result?.p95Ms   ?? null,
        errorRate: result?.errorRate ?? null,
      };
    });
  }, [plan, nSteps, steps]);

  const failStep      = steps.find(s => s.verdict === "FAIL");
  const maxTestedVUs  = steps.at(-1)?.users ?? plan?.maxUsers ?? 0;
  const isTerminal    = displayStatus === "COMPLETED" || displayStatus === "FAILED" || displayStatus === "CANCELLED";

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN DETAIL</div>
            <h1>{run?.request.name ?? id}</h1>
            <p className="lede">
              {run
                ? isStepRun
                  ? `${nSteps} steps · ${plan!.startUsers}→${plan!.maxUsers} VUs · breaking-point finder`
                  : `${run.request.users} VUs · ${run.request.durationSeconds}s · ${run.request.pattern.toLowerCase().replace("_", "-")}`
                : "Loading…"}
            </p>
          </div>
          <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
            <ConnectionBadge live={isLive} state={connectionState} />
            {displayStatus && displayStatus !== "RUNNING" && <Status tone={statusTone}>{displayStatus.toLowerCase()}</Status>}
            {!isLive && id && !isStepRun && (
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

        {/* ── staircase section (step runs only) ── */}
        {isStepRun && plan && (
          <section className="panel chart-panel" style={{ marginTop: "1.5rem" }}>
            <div className="panel-head">
              <div>
                <p className="eyebrow">BREAKING-POINT FINDER</p>
                <p className="muted">
                  {nSteps} steps · {plan.startUsers}→{plan.maxUsers} VUs ·
                  {" "}p95 budget {plan.sloP95Ms} ms · error budget {(plan.sloMaxErrorRate * 100).toFixed(1)}%
                </p>
              </div>
            </div>

            {/* Result banner — shown when run is finished */}
            {isTerminal && steps.length > 0 && (
              <div style={{
                display: "flex", alignItems: "center", gap: 12, padding: "10px 14px", marginBottom: 16,
                border: `1px solid ${failStep ? "#633c34" : "#345348"}`,
                background: failStep ? "#301f1d" : "#1e2b27",
                borderRadius: 3,
              }}>
                <span style={{ fontSize: 20 }}>{failStep ? "⚠" : "✓"}</span>
                <div>
                  <strong style={{ display: "block", fontSize: 13, color: failStep ? "#d98875" : "#87c7aa" }}>
                    {failStep
                      ? `Breaking point: ${failStep.users} VUs`
                      : `No breaking point found`}
                  </strong>
                  <span style={{ display: "block", fontSize: 11, color: "#8b928e", marginTop: 2 }}>
                    {failStep
                      ? `SLO violated at ${failStep.users} virtual users${failStep.humanReason ? ` — ${failStep.humanReason}` : ""}`
                      : `System held up to ${maxTestedVUs} VUs within SLO`}
                  </span>
                </div>
              </div>
            )}

            {/* Staircase BarChart */}
            <div>
              <p className="eyebrow" style={{ marginBottom: 8 }}>STAIRCASE — users per step (colour = verdict)</p>
              <ResponsiveContainer width="100%" height={160}>
                <BarChart data={stairData} margin={{ top: 4, right: 8, left: -20, bottom: 0 }}>
                  <XAxis dataKey="users" tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false}
                    label={{ value: "VUs", position: "insideBottomRight", offset: -4, fill: "#78818b", fontSize: 10 }} />
                  <YAxis tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false} />
                  <Tooltip
                    isAnimationActive={false}
                    contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }}
                    formatter={(_: unknown, __: string, props: { payload?: { verdict?: string; p95Ms?: number | null; errorRate?: number | null } }) => {
                      const p = props.payload ?? {};
                      const verdict  = p.verdict ?? "PENDING";
                      const p95str   = p.p95Ms   != null ? `${p.p95Ms.toFixed(1)} ms` : "—";
                      const errStr   = p.errorRate != null ? `${(p.errorRate * 100).toFixed(2)}%` : "—";
                      return [`${verdict} · p95 ${p95str} · err ${errStr}`, ""];
                    }}
                    labelFormatter={(label: number) => `${label} VUs`}
                  />
                  <Bar dataKey="users" isAnimationActive={false} radius={[2, 2, 0, 0]}>
                    {stairData.map((entry, i) => (
                      <Cell key={i} fill={VERDICT_COLOR[entry.verdict] ?? "#343b43"} />
                    ))}
                  </Bar>
                </BarChart>
              </ResponsiveContainer>
            </div>

            {/* Step table */}
            {steps.length > 0 && (
              <div style={{ marginTop: 20 }}>
                <p className="eyebrow" style={{ marginBottom: 8 }}>STEP RESULTS</p>
                {/* header */}
                <div style={{
                  display: "grid",
                  gridTemplateColumns: "60px 70px 90px 90px 100px 100px",
                  gap: 8, padding: "8px 0", borderBottom: "1px solid #2b3339",
                  color: "#69747d", fontFamily: "IBM Plex Mono, monospace",
                  fontSize: 10, textTransform: "uppercase", letterSpacing: "0.08em",
                }}>
                  <span>Step</span>
                  <span>VUs</span>
                  <span>Verdict</span>
                  <span>Requests</span>
                  <span>p95 (ms)</span>
                  <span>Error rate</span>
                </div>
                {steps.map(s => (
                  <div key={s.stepIndex} style={{
                    display: "grid",
                    gridTemplateColumns: "60px 70px 90px 90px 100px 100px",
                    gap: 8, padding: "9px 0", borderBottom: "1px solid #272f36",
                    fontSize: 12, color: "#b6bebd", alignItems: "center",
                  }}>
                    <span style={{ fontFamily: "IBM Plex Mono, monospace", color: "#78818b" }}>#{s.stepIndex + 1}</span>
                    <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{s.users}</span>
                    <span style={{ color: VERDICT_COLOR[s.verdict], fontFamily: "IBM Plex Mono, monospace", fontSize: 11 }}>
                      {s.verdict}
                    </span>
                    <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{s.requests}</span>
                    <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>
                      {s.p95Ms != null ? s.p95Ms.toFixed(1) : "—"}
                    </span>
                    <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>
                      {s.errorRate != null ? `${(s.errorRate * 100).toFixed(2)}%` : "—"}
                    </span>
                  </div>
                ))}
              </div>
            )}
          </section>
        )}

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
