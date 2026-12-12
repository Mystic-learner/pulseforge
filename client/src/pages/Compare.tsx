import { useEffect, useMemo, useState } from "react";
import { useLocation } from "wouter";
import {
  LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, ReferenceLine, Legend,
} from "recharts";
import { toast } from "sonner";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { api, ApiError } from "@/lib/api";
import { useRuns } from "@/hooks/useRuns";
import type { Run, CompareResult, MetricResult } from "@/types";

// ── helpers ──────────────────────────────────────────────────────────────────

function relativeDate(iso: string): string {
  const diff = Date.now() - new Date(iso).getTime();
  const mins = Math.floor(diff / 60000);
  if (mins < 1) return "just now";
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(mins / 60);
  if (hrs < 24) return `${hrs}h ago`;
  return `${Math.floor(hrs / 24)}d ago`;
}

function urlPath(url: string): string {
  try { return new URL(url).pathname; } catch { return url; }
}

function isSameTest(a: Run, b: Run): boolean {
  return (
    a.request.method.toUpperCase() === b.request.method.toUpperCase() &&
    a.request.users === b.request.users &&
    a.request.pattern === b.request.pattern &&
    urlPath(a.request.url) === urlPath(b.request.url)
  );
}

const METRIC_LABEL: Record<string, string> = {
  p95Ms: "p95",
  p99Ms: "p99",
  errorRate: "Error Rate",
  throughput: "Throughput",
  p50Ms: "p50 (info)",
};

function metricLabel(name: string): string {
  return METRIC_LABEL[name] ?? name;
}

function metricUnit(name: string): string {
  if (name === "errorRate") return "pp";
  if (name === "throughput") return "req/s";
  return "ms";
}

function fmtMetricVal(name: string, v: number | null): string {
  if (v == null) return "—";
  if (name === "errorRate") return `${(v * 100).toFixed(2)}%`;
  if (name === "throughput") return `${v.toFixed(1)} req/s`;
  return `${v.toFixed(1)} ms`;
}

function fmtAbsChange(name: string, v: number | null): string {
  if (v == null) return "—";
  const sign = v > 0 ? "+" : "";
  if (name === "errorRate") return `${sign}${(v * 100).toFixed(2)} pp`;
  if (name === "throughput") return `${sign}${v.toFixed(1)} req/s`;
  return `${sign}${v.toFixed(1)} ms`;
}

function fmtPct(v: number | null): string {
  if (v == null) return "—";
  return `${v > 0 ? "+" : ""}${v.toFixed(1)}%`;
}

function confidenceWords(level: string | null): string {
  if (level === "HIGH") return "strong evidence";
  if (level === "MEDIUM") return "moderate evidence";
  if (level === "LOW") return "weak evidence (low confidence)";
  return "";
}

function supportText(m: MetricResult): string {
  if (!m.support) return "—";
  const { method, value, n, level } = m.support;
  if (method === "probability_of_superiority" && value != null) {
    const pct = (value * 100).toFixed(0);
    if (m.direction === "WORSE") return `slower in ${pct}% of second-pairs (n=${n}) · ${level}`;
    if (m.direction === "BETTER") return `faster in ${pct}% of second-pairs (n=${n}) · ${level}`;
    return `${pct}% pairs equal (n=${n}) · ${level}`;
  }
  if (method === "z_score" && value != null) {
    return `z=${value.toFixed(1)} (n=${n}) · ${level}`;
  }
  return `n=${n} · ${level}`;
}

// ── run picker ────────────────────────────────────────────────────────────────

function RunPicker({
  label, runs, value, otherRun, onChange,
}: {
  label: string;
  runs: Run[];
  value: string;
  otherRun: Run | null;
  onChange: (id: string) => void;
}) {
  return (
    <div style={{ flex: 1, minWidth: 0 }}>
      <div style={{ fontSize: 10, color: "#69747d", textTransform: "uppercase", letterSpacing: "0.08em", marginBottom: 6 }}>
        {label}
      </div>
      <select
        value={value}
        onChange={e => onChange(e.target.value)}
        style={{
          width: "100%", background: "#0f1319", color: "#e2e8f0",
          border: "1px solid #293039", borderRadius: 4, padding: "8px 10px",
          fontSize: 13, cursor: "pointer",
        }}
      >
        <option value="">— select a run —</option>
        {runs.map(r => (
          <option key={r.id} value={r.id}>
            {r.isBaseline ? "★ " : ""}
            {r.request.name}
            {otherRun && isSameTest(r, otherRun) ? " (this test)" : ""}
            {" · "}
            {relativeDate(r.createdAt)}
            {" · "}
            {r.metrics.p95Ms != null ? `p95 ${r.metrics.p95Ms.toFixed(0)} ms` : "no data"}
          </option>
        ))}
      </select>
      {value && (() => {
        const r = runs.find(x => x.id === value);
        if (!r) return null;
        return (
          <div style={{ marginTop: 6, fontSize: 11, color: "#78818b" }}>
            {r.request.users} VUs · {r.request.pattern.toLowerCase().replace("_", "-")} · {r.request.durationSeconds}s
            {r.isBaseline && <span style={{ marginLeft: 6, color: "#F2B84B" }}>★ baseline</span>}
          </div>
        );
      })()}
    </div>
  );
}

// ── metric row ────────────────────────────────────────────────────────────────

function MetricRow({ m }: { m: MetricResult }) {
  const isWorseBeyond = m.direction === "WORSE" && m.beyondThreshold;
  const isBetterBeyond = m.direction === "BETTER" && m.beyondThreshold;
  const changeColor = isWorseBeyond ? "#e05252" : isBetterBeyond ? "#4ade80"
    : (m.direction === "WORSE" || m.direction === "BETTER") ? "#F2B84B" : "#78818b";

  return (
    <div style={{
      display: "grid",
      gridTemplateColumns: "120px 1fr 1fr 90px 80px 1fr 100px",
      gap: 8, padding: "9px 0", borderBottom: "1px solid #12171b",
      fontSize: 12, color: "#b6bebd", alignItems: "center",
    }}>
      <span style={{ fontFamily: "IBM Plex Mono, monospace", fontSize: 11 }}>
        {metricLabel(m.name)}
        {!m.countsTowardRegression && (
          <span style={{ display: "block", color: "#555f69", fontSize: 10 }}>informational</span>
        )}
      </span>
      <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{fmtMetricVal(m.name, m.baseline)}</span>
      <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{fmtMetricVal(m.name, m.current)}</span>
      <span style={{ fontFamily: "IBM Plex Mono, monospace", color: changeColor }}>
        {fmtAbsChange(m.name, m.absoluteChange)}
      </span>
      <span style={{ fontFamily: "IBM Plex Mono, monospace", color: changeColor }}>
        {fmtPct(m.percentChange)}
      </span>
      <span style={{ color: "#78818b", fontSize: 11 }}>{supportText(m)}</span>
      <span>
        {m.countsTowardRegression ? (
          isWorseBeyond ? <Status tone="red">WORSE</Status>
          : isBetterBeyond ? <Status tone="green">BETTER</Status>
          : <Status tone="blue">WITHIN THRESHOLD</Status>
        ) : (
          <span style={{ color: "#555f69", fontSize: 11 }}>informational</span>
        )}
      </span>
    </div>
  );
}

// ── main component ────────────────────────────────────────────────────────────

export default function Compare() {
  const [location, navigate] = useLocation();
  const { runs, refresh } = useRuns();

  const urlParams = useMemo(() => {
    const qs = location.includes("?") ? location.split("?")[1] : "";
    return new URLSearchParams(qs);
  }, [location]);

  const completedRuns = useMemo(
    () => runs.filter(r => r.status === "COMPLETED"),
    [runs]
  );

  const [baselineId, setBaselineId] = useState(urlParams.get("baseline") ?? "");
  const [currentId, setCurrentId]   = useState(urlParams.get("current")  ?? "");

  // Thresholds (overrides only — backend uses defaults for unset ones)
  const [latencyPct, setLatencyPct]   = useState("");
  const [latencyAbs, setLatencyAbs]   = useState("");
  const [errorRatePp, setErrorRatePp] = useState("");
  const [minReqs, setMinReqs]         = useState("");
  const [inclThr, setInclThr]         = useState(false);

  const [result, setResult]   = useState<CompareResult | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError]     = useState<string | null>(null);

  const baselineRun = completedRuns.find(r => r.id === baselineId) ?? null;
  const currentRun  = completedRuns.find(r => r.id === currentId)  ?? null;

  // Sync URL when pickers change
  useEffect(() => {
    const p = new URLSearchParams();
    if (baselineId) p.set("baseline", baselineId);
    if (currentId)  p.set("current",  currentId);
    const qs = p.toString();
    navigate(`/compare${qs ? "?" + qs : ""}`, { replace: true });
  }, [baselineId, currentId]);

  // Auto-run when both IDs are present in the URL on mount
  useEffect(() => {
    const b = urlParams.get("baseline");
    const c = urlParams.get("current");
    if (b && c && b !== c) {
      setBaselineId(b);
      setCurrentId(c);
    }
  }, []);

  function buildThresholds() {
    const t: Record<string, number | boolean> = {};
    if (latencyPct)   t.latencyPctThreshold   = parseFloat(latencyPct);
    if (latencyAbs)   t.latencyAbsMsThreshold = parseFloat(latencyAbs);
    if (errorRatePp)  t.errorRatePpThreshold  = parseFloat(errorRatePp);
    if (minReqs)      t.minRequestsPerRun      = parseInt(minReqs, 10);
    t.includeThroughput = inclThr;
    return t as Parameters<typeof api.compare>[2];
  }

  async function runCompare() {
    if (!baselineId || !currentId || baselineId === currentId) return;
    setLoading(true);
    setError(null);
    setResult(null);
    try {
      const r = await api.compare(baselineId, currentId, buildThresholds());
      setResult(r);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Comparison failed");
    } finally {
      setLoading(false);
    }
  }

  async function useBaseline() {
    if (!currentId) return;
    try {
      const r = await api.compareWithBaseline(currentId, buildThresholds());
      // Extract baseline id from result if possible, otherwise just show result
      setResult(r);
      // find baseline in runs
      const b = completedRuns.find(run => run.isBaseline && currentRun && isSameTest(run, currentRun) && run.id !== currentId);
      if (b) setBaselineId(b.id);
    } catch (e) {
      toast.error("No baseline found", { description: e instanceof ApiError ? e.message : "No baseline set for this test." });
    }
  }

  // ── overlay chart data ───────────────────────────────────────────────────
  const seriesData = useMemo(() => {
    if (!result) return [];
    const maxSec = Math.max(
      0,
      ...result.series.baseline.map(p => p.second),
      ...result.series.current.map(p => p.second),
    );
    const bMap = new Map(result.series.baseline.map(p => [p.second, p.p95Ms]));
    const cMap = new Map(result.series.current.map(p => [p.second, p.p95Ms]));
    return Array.from({ length: maxSec + 1 }, (_, i) => ({
      second: i,
      baseline: bMap.get(i) ?? null,
      current: cMap.get(i) ?? null,
    }));
  }, [result]);

  // SLO budget line — only if both runs have the same p95 SLO
  const sloBudget = useMemo(() => {
    if (!baselineRun?.slo?.p95Ms || !currentRun?.slo?.p95Ms) return null;
    if (baselineRun.slo.p95Ms !== currentRun.slo.p95Ms) return null;
    return baselineRun.slo.p95Ms;
  }, [baselineRun, currentRun]);

  // ── status banner config ─────────────────────────────────────────────────
  const statusConfig = {
    REGRESSION:   { bg: "#2a1515", border: "#633c34", color: "#e05252", label: "REGRESSION" },
    IMPROVEMENT:  { bg: "#0f2318", border: "#2d6448", color: "#4ade80", label: "IMPROVEMENT" },
    NO_CHANGE:    { bg: "#111820", border: "#2b3339", color: "#94a3b8", label: "NO CHANGE" },
    INCONCLUSIVE: { bg: "#1c1a0d", border: "#6b5a1a", color: "#F2B84B", label: "INCONCLUSIVE" },
  } as const;

  const noBaselineForCurrent = currentRun && !completedRuns.some(
    r => r.isBaseline && r.id !== currentId && isSameTest(r, currentRun)
  );

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN COMPARISON</div>
            <h1>Compare two runs</h1>
            <p className="lede">Pick a baseline and a current run. PulseForge says whether performance changed and how confident it is.</p>
          </div>
        </div>

        {/* ── pickers ── */}
        <section className="panel" style={{ padding: "16px 20px", marginBottom: "1rem" }}>
          <div style={{ display: "flex", gap: 12, alignItems: "flex-start", flexWrap: "wrap" }}>
            <RunPicker
              label="Baseline"
              runs={completedRuns}
              value={baselineId}
              otherRun={currentRun}
              onChange={id => { setBaselineId(id); setResult(null); }}
            />

            <div style={{ display: "flex", flexDirection: "column", alignItems: "center", justifyContent: "center", paddingTop: 24, gap: 8, minWidth: 60 }}>
              <span style={{ color: "#555f69", fontSize: 13, fontWeight: 600 }}>VS</span>
              <button
                className="text-link"
                style={{ fontSize: 11, color: noBaselineForCurrent ? "#555f69" : "#75A9C9", cursor: noBaselineForCurrent ? "not-allowed" : "pointer" }}
                disabled={!currentId || !!noBaselineForCurrent}
                onClick={useBaseline}
                title="Set baseline from this run's saved baseline"
              >
                Use baseline
              </button>
            </div>

            <RunPicker
              label="Current"
              runs={completedRuns}
              value={currentId}
              otherRun={baselineRun}
              onChange={id => { setCurrentId(id); setResult(null); }}
            />
          </div>

          <div style={{ marginTop: 16, display: "flex", gap: 10, alignItems: "center", flexWrap: "wrap" }}>
            <Button
              className="ghost-button"
              disabled={!baselineId || !currentId || baselineId === currentId || loading}
              onClick={runCompare}
              style={{ minWidth: 100 }}
            >
              {loading ? "Comparing…" : "Compare"}
            </Button>

            {baselineId === currentId && baselineId && (
              <span style={{ color: "#F2B84B", fontSize: 12 }}>Select two different runs.</span>
            )}
          </div>

          {/* Thresholds panel */}
          <details style={{ marginTop: 14 }}>
            <summary style={{ cursor: "pointer", fontSize: 11, color: "#69747d", textTransform: "uppercase", letterSpacing: "0.08em", userSelect: "none" }}>
              Thresholds
            </summary>
            <div style={{ display: "flex", gap: 12, flexWrap: "wrap", marginTop: 12 }}>
              {[
                { label: "Latency change (%)", val: latencyPct, set: setLatencyPct, placeholder: "10" },
                { label: "Latency floor (ms)", val: latencyAbs, set: setLatencyAbs, placeholder: "5" },
                { label: "Error rate floor (pp)", val: errorRatePp, set: setErrorRatePp, placeholder: "0.5" },
                { label: "Min requests / run", val: minReqs, set: setMinReqs, placeholder: "100" },
              ].map(({ label, val, set, placeholder }) => (
                <label key={label} style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 11, color: "#78818b", minWidth: 140 }}>
                  {label}
                  <Input
                    type="number"
                    value={val}
                    onChange={e => set(e.target.value)}
                    placeholder={placeholder}
                    style={{ fontSize: 12 }}
                  />
                </label>
              ))}
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 11, color: "#78818b", justifyContent: "flex-end" }}>
                <span>Include throughput</span>
                <label style={{ display: "flex", gap: 6, alignItems: "center", cursor: "pointer", paddingBottom: 8 }}>
                  <input type="checkbox" checked={inclThr} onChange={e => setInclThr(e.target.checked)} />
                  <span style={{ fontSize: 11, color: "#78818b" }}>Count toward verdict</span>
                </label>
              </label>
            </div>
          </details>
        </section>

        {/* ── loading / error ── */}
        {loading && (
          <div style={{ padding: "2rem", textAlign: "center", color: "#78818b" }}>Comparing…</div>
        )}
        {error && (
          <div className="guardrail" style={{ borderColor: "#633c34" }}>
            <strong>Error</strong><span>{error}</span>
          </div>
        )}

        {/* ── empty state ── */}
        {!loading && !error && !result && (
          <div className="panel no-data">
            {!baselineId && !currentId
              ? <>Select two completed runs to compare them.<span>Use the pickers above, or mark a run as baseline first.</span></>
              : !baselineId || !currentId
              ? <>Select a second run to compare.</>
              : <>Click Compare to see the result.</>}
          </div>
        )}

        {/* ── results ── */}
        {result && (() => {
          const cfg = statusConfig[result.status] ?? statusConfig.INCONCLUSIVE;
          return (
            <>
              {/* Descriptive mode banner */}
              {!result.comparable && (
                <div style={{ padding: "10px 16px", background: "#111820", border: "1px solid #2b3339", borderRadius: 4, marginBottom: 12, fontSize: 12, color: "#78818b" }}>
                  Numbers shown are descriptive only — not a regression verdict.
                </div>
              )}

              {/* Status banner */}
              <div style={{
                padding: "16px 20px", borderRadius: 4, marginBottom: 16,
                background: cfg.bg, border: `1px solid ${cfg.border}`,
              }}>
                <div style={{ fontSize: 22, fontWeight: 700, color: cfg.color, letterSpacing: "0.04em" }}>
                  {cfg.label}
                  {result.confidence && (
                    <span style={{ fontSize: 13, fontWeight: 400, color: "#78818b", marginLeft: 12 }}>
                      · {confidenceWords(result.confidence)}
                    </span>
                  )}
                </div>
                <div style={{ marginTop: 6, fontSize: 13, color: "#b6bebd" }}>{result.summary}</div>
              </div>

              {/* Blockers */}
              {result.blockers.length > 0 && (
                <div style={{ padding: "12px 16px", background: "#1a0505", border: "1px solid #633c34", borderRadius: 4, marginBottom: 12 }}>
                  <div style={{ fontSize: 11, color: "#e05252", textTransform: "uppercase", letterSpacing: "0.08em", marginBottom: 6 }}>
                    These issues prevent a verdict:
                  </div>
                  {result.blockers.map((b, i) => (
                    <div key={i} style={{ fontSize: 12, color: "#b6bebd", padding: "2px 0" }}>· {b}</div>
                  ))}
                </div>
              )}

              {/* Warnings */}
              {result.warnings.length > 0 && (
                <div style={{ padding: "12px 16px", background: "#1c1007", border: "1px solid #6b5a1a", borderRadius: 4, marginBottom: 12 }}>
                  <div style={{ fontSize: 11, color: "#F2B84B", textTransform: "uppercase", letterSpacing: "0.08em", marginBottom: 6 }}>
                    These lower confidence:
                  </div>
                  {result.warnings.map((w, i) => (
                    <div key={i} style={{ fontSize: 12, color: "#b6bebd", padding: "2px 0" }}>· {w}</div>
                  ))}
                </div>
              )}

              {/* Metrics table */}
              <section className="panel" style={{ marginBottom: "1rem" }}>
                <div style={{ padding: "10px 14px 0", fontSize: 11, color: "#78818b", textTransform: "uppercase", letterSpacing: "0.08em" }}>
                  Metrics
                </div>
                <div style={{ padding: "4px 14px 12px" }}>
                  <div style={{
                    display: "grid",
                    gridTemplateColumns: "120px 1fr 1fr 90px 80px 1fr 100px",
                    gap: 8, padding: "8px 0 4px",
                    fontSize: 10, color: "#69747d",
                    textTransform: "uppercase", letterSpacing: "0.08em",
                    borderBottom: "1px solid #1d2228",
                  }}>
                    <span>Metric</span>
                    <span>Baseline</span>
                    <span>Current</span>
                    <span>Change</span>
                    <span>% Change</span>
                    <span>Support</span>
                    <span>Verdict</span>
                  </div>
                  {result.metrics.map(m => <MetricRow key={m.name} m={m} />)}
                </div>
              </section>

              {/* Overlay chart */}
              {seriesData.length > 0 && (
                <section className="panel chart-panel" style={{ marginBottom: "1rem" }}>
                  <div className="panel-head">
                    <div>
                      <p className="eyebrow">P95 LATENCY OVER TIME</p>
                      <p className="muted">per-second p95 — baseline (blue) vs current (orange)</p>
                    </div>
                  </div>
                  <div style={{ position: "relative" }}>
                    <ResponsiveContainer width="100%" height={220}>
                      <LineChart data={seriesData}>
                        <CartesianGrid stroke="#293039" strokeDasharray="2 5" vertical={false} />
                        <XAxis dataKey="second" tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false}
                          label={{ value: "second", position: "insideBottomRight", offset: -4, fill: "#78818b", fontSize: 10 }} />
                        <YAxis tick={{ fill: "#78818b", fontSize: 11 }} axisLine={false} tickLine={false}
                          label={{ value: "ms", angle: -90, position: "insideLeft", fill: "#78818b", fontSize: 11 }} />
                        <Tooltip
                          isAnimationActive={false}
                          contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }}
                          formatter={(val: number, name: string) => [`${val != null ? val.toFixed(1) : "—"} ms`, name]}
                          labelFormatter={(s: number) => `second ${s}`}
                        />
                        <Legend wrapperStyle={{ fontSize: 12, color: "#78818b" }} />
                        {sloBudget && (
                          <ReferenceLine y={sloBudget} stroke="#F2B84B" strokeDasharray="4 3"
                            label={{ value: `SLO ${sloBudget} ms`, fill: "#F2B84B", fontSize: 10 }} />
                        )}
                        <Line type="monotone" dataKey="baseline" stroke="#75A9C9" strokeWidth={2} dot={false} isAnimationActive={false} name="Baseline" connectNulls={false} />
                        <Line type="monotone" dataKey="current"  stroke="#f59e0b" strokeWidth={2} dot={false} isAnimationActive={false} name="Current"  connectNulls={false} />
                      </LineChart>
                    </ResponsiveContainer>
                    {!result.comparable && (
                      <div style={{
                        position: "absolute", top: 8, right: 12,
                        fontSize: 11, color: "#555f69",
                        background: "#0f1319", padding: "2px 8px", borderRadius: 3,
                        border: "1px solid #293039",
                      }}>
                        Descriptive only — not a regression verdict
                      </div>
                    )}
                  </div>
                </section>
              )}

              {/* SLO change */}
              {result.sloChange?.callout && (
                <div style={{
                  padding: "12px 16px", borderRadius: 4, marginBottom: "1rem",
                  background: result.sloChange.current === "FAIL" ? "#1a0505" : "#0f2318",
                  border: `1px solid ${result.sloChange.current === "FAIL" ? "#633c34" : "#2d6448"}`,
                }}>
                  <strong style={{ fontSize: 13, color: result.sloChange.current === "FAIL" ? "#e05252" : "#4ade80" }}>
                    SLO: {result.sloChange.callout}
                  </strong>
                  <div style={{ fontSize: 12, color: "#78818b", marginTop: 4 }}>
                    Baseline: {result.sloChange.baseline ?? "—"} → Current: {result.sloChange.current ?? "—"}
                  </div>
                </div>
              )}

              {/* Capacity (step runs) */}
              {result.capacity && (
                <section className="panel" style={{ marginBottom: "1rem" }}>
                  <div style={{ padding: "10px 14px 0", fontSize: 11, color: "#78818b", textTransform: "uppercase", letterSpacing: "0.08em" }}>
                    Capacity Comparison
                  </div>
                  <div style={{ padding: "12px 14px" }}>
                    {(() => {
                      const cap = result.capacity!;
                      const capCfg = statusConfig[cap.status] ?? statusConfig.INCONCLUSIVE;
                      return (
                        <>
                          <div style={{ marginBottom: 12 }}>
                            <Status tone={cap.status === "REGRESSION" ? "red" : cap.status === "IMPROVEMENT" ? "green" : cap.status === "NO_CHANGE" ? "blue" : "amber"}>
                              {cap.status.replace("_", " ")}
                            </Status>
                            <span style={{ marginLeft: 10, fontSize: 12, color: "#78818b" }}>{cap.resolution}</span>
                          </div>
                          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr 1fr 1fr 1fr", gap: 12 }}>
                            {[
                              { label: "Safe users (baseline)", val: cap.baselineSafe },
                              { label: "Safe users (current)",  val: cap.currentSafe },
                              { label: "Break users (baseline)", val: cap.baselineBreak },
                              { label: "Break users (current)",  val: cap.currentBreak },
                              { label: "Peak throughput (baseline)", val: cap.baselinePeakThroughput, suffix: " req/s" },
                              { label: "Peak throughput (current)",  val: cap.currentPeakThroughput,  suffix: " req/s" },
                            ].map(({ label, val, suffix }) => (
                              <div key={label} style={{ background: "#0f1319", border: "1px solid #1d2228", borderRadius: 4, padding: "10px 12px" }}>
                                <div style={{ fontSize: 10, color: "#555f69", marginBottom: 4 }}>{label}</div>
                                <div style={{ fontSize: 16, fontWeight: 600, color: "#e2e8f0", fontFamily: "IBM Plex Mono, monospace" }}>
                                  {val != null ? `${val}${suffix ?? ""}` : "—"}
                                </div>
                              </div>
                            ))}
                          </div>
                        </>
                      );
                    })()}
                  </div>
                </section>
              )}

              <div style={{ fontSize: 10, color: "#555f69", marginTop: 8 }}>
                Rule set {result.ruleSetVersion} · generated {new Date(result.generatedAt).toLocaleString()}
              </div>
            </>
          );
        })()}
      </div>
    </Layout>
  );
}
