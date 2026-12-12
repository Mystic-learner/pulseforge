import { useEffect, useState } from "react";
import { useParams, useLocation } from "wouter";
import { Square } from "lucide-react";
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
import type { Run } from "@/types";

function ConnectionBadge({ state }: { state: string }) {
  const tone = state === "live" ? "green" : state === "ended" ? "amber" : "amber";
  const label = state === "live" ? "LIVE" : state === "reconnecting" ? "RECONNECTING" : "ENDED";
  return (
    <Status tone={tone}>
      {state === "live" && (
        <span className="pulse-indicator" style={{ display: "inline-flex", gap: 2, marginRight: 4 }}>
          <span /><span /><span />
        </span>
      )}
      {label}
    </Status>
  );
}

export default function RunDetail() {
  const { id } = useParams<{ id: string }>();
  const [, navigate] = useLocation();
  const [run, setRun] = useState<Run | null>(null);
  const [elapsed, setElapsed] = useState(0);
  const [stopping, setStopping] = useState(false);

  const { samples, connectionState, runStatus, failureReason } = useEventSource(
    id ? api.eventsUrl(id) : null
  );

  // Load run metadata once
  useEffect(() => {
    if (!id) return;
    api.getRun(id).then(setRun).catch(() => navigate("/runs"));
  }, [id]);

  // Progress bar
  useEffect(() => {
    if (!run?.startedAt || connectionState === "ended") return;
    const start = new Date(run.startedAt).getTime();
    const id = setInterval(() => {
      setElapsed(Math.floor((Date.now() - start) / 1000));
    }, 1000);
    return () => clearInterval(id);
  }, [run?.startedAt, connectionState]);

  async function stop() {
    if (!id) return;
    setStopping(true);
    try {
      await api.stopRun(id);
      toast.success("Stop requested", { description: "The run will finish its current second." });
    } catch (e) {
      toast.error("Could not stop", { description: e instanceof ApiError ? e.message : "Unknown error" });
      setStopping(false);
    }
  }

  const isRunning = (runStatus ?? run?.status) === "RUNNING";
  const duration = run?.request.durationSeconds ?? 0;
  const progress = duration > 0 ? Math.min(100, (elapsed / duration) * 100) : 0;

  // Derive live stat cards from last sample's cumulative
  const lastSample = samples[samples.length - 1];
  const cum = lastSample?.cumulative;
  const liveRequests  = cum ? String(cum.totalRequests) : "No data available";
  const liveSuccessRt = cum && cum.totalRequests > 0
    ? `${(((cum.totalRequests - cum.totalErrors) / cum.totalRequests) * 100).toFixed(1)}%`
    : "No data available";
  const liveP95       = cum?.p95 != null ? `${cum.p95.toFixed(0)} ms` : "No data available";
  const liveThroughput = lastSample ? `${lastSample.throughput} req/s` : "No data available";

  const statusTone =
    runStatus === "COMPLETED" ? "green"
    : runStatus === "FAILED" || runStatus === "CANCELLED" ? "red"
    : "amber";

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> LIVE RUN</div>
            <h1>{run?.request.name ?? id}</h1>
            <p className="lede">
              {run ? `${run.request.users} VUs · ${run.request.durationSeconds}s · ${run.request.pattern.toLowerCase().replace("_", "-")}` : "Loading…"}
            </p>
          </div>
          <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
            <ConnectionBadge state={connectionState} />
            {runStatus && runStatus !== "RUNNING" && (
              <Status tone={statusTone}>{runStatus.toLowerCase()}</Status>
            )}
            {isRunning && (
              <Button
                className="ghost-button"
                disabled={stopping}
                onClick={stop}
                style={{ display: "flex", alignItems: "center", gap: 6 }}
              >
                <Square size={13} fill="currentColor" /> {stopping ? "Stopping…" : "Stop"}
              </Button>
            )}
          </div>
        </div>

        {failureReason && (
          <div className="guardrail" style={{ margin: "0 0 1rem" }}>
            <strong>{runStatus === "CANCELLED" ? "Cancelled" : "Failed"}</strong>
            <span>{failureReason}</span>
          </div>
        )}

        {/* Progress bar */}
        {duration > 0 && (
          <div style={{ background: "#1d2228", borderRadius: 4, height: 6, margin: "0 0 1.5rem", overflow: "hidden" }}>
            <div style={{
              height: "100%",
              background: "#F2B84B",
              width: `${progress}%`,
              transition: "width 1s linear",
            }} />
          </div>
        )}

        {/* Stat cards */}
        <div className="metrics-grid">
          <Metric label="Total requests" value={liveRequests}  note="cumulative" />
          <Metric label="Success rate"   value={liveSuccessRt} note="2xx only"   accent="metric-green" />
          <Metric label="Current p95"    value={liveP95}       note="cumulative" accent="metric-amber" />
          <Metric label="Throughput"     value={liveThroughput} note="this second" />
        </div>

        {/* Main chart: p95 latency + throughput */}
        <section className="panel chart-panel" style={{ marginTop: "1.5rem" }}>
          <div className="panel-head">
            <div>
              <p className="eyebrow">OBSERVED TELEMETRY</p>
              <p className="muted">p95 latency (ms) and requests per second — one point per second</p>
            </div>
          </div>
          {samples.length ? (
            <ResponsiveContainer width="100%" height={260}>
              <ComposedChart data={samples} isAnimationActive={false}>
                <CartesianGrid stroke="#293039" strokeDasharray="2 5" vertical={false} />
                <XAxis dataKey="second" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false} label={{ value: "second", position: "insideBottomRight", fill: "#78818b", fontSize: 11 }} />
                <YAxis yAxisId="lat" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false} label={{ value: "ms", angle: -90, position: "insideLeft", fill: "#78818b", fontSize: 11 }} />
                <YAxis yAxisId="rps" orientation="right" tick={{ fill: "#75A9C9", fontSize: 11 }} axisLine={false} tickLine={false} />
                <Tooltip
                  isAnimationActive={false}
                  contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }}
                  formatter={(val: number, name: string) => [
                    name === "p95" ? `${val} ms` : `${val} req`,
                    name === "p95" ? "p95 latency" : "requests",
                  ]}
                  labelFormatter={(s: number) => `second ${s} · ${samples[s]?.requests ?? 0} requests`}
                />
                <Legend wrapperStyle={{ fontSize: 12, color: "#78818b" }} />
                <Line yAxisId="lat" type="monotone" dataKey="p95"      stroke="#F2B84B" strokeWidth={2} dot={false} isAnimationActive={false} name="p95" connectNulls={false} />
                <Bar  yAxisId="rps" dataKey="requests"                 fill="#75A9C9"   opacity={0.5}  isAnimationActive={false} name="req/s" />
              </ComposedChart>
            </ResponsiveContainer>
          ) : (
            <div className="no-data">No data yet<span>Samples appear as requests complete.</span></div>
          )}
        </section>

        <div className="dashboard-grid" style={{ marginTop: "1rem" }}>
          {/* Active users chart */}
          <section className="panel chart-panel">
            <div className="panel-head">
              <div><p className="eyebrow">ACTIVE USERS</p><p className="muted">Crowd shape over time</p></div>
            </div>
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

          {/* Errors per second */}
          <section className="panel chart-panel">
            <div className="panel-head">
              <div><p className="eyebrow">ERRORS PER SECOND</p><p className="muted">Non-2xx and transport failures</p></div>
            </div>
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
          {(runStatus === "COMPLETED" || runStatus === "FAILED" || runStatus === "CANCELLED") && (
            <button className="text-link" onClick={() => navigate("/report")}>View full report →</button>
          )}
        </div>
      </div>
    </Layout>
  );
}
