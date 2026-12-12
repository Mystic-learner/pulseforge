import { useEffect, useState } from "react";
import { useParams, useLocation } from "wouter";
import { FileDown, FileText, Copy, Check, Printer } from "lucide-react";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { Metric } from "@/components/Metric";
import { Button } from "@/components/ui/button";
import { api, ApiError } from "@/lib/api";
import { useRuns } from "@/hooks/useRuns";
import type { ReportModel } from "@/types";

function fmtMs(v: number | null | undefined): string {
  if (v == null) return "—";
  return `${v.toFixed(1)} ms`;
}
function fmtDate(iso: string): string {
  try { return new Date(iso).toLocaleString(); } catch { return iso; }
}

const STEP_VERDICT_COLOR: Record<string, string> = {
  PASS: "#4ade80",
  FAIL: "#e05252",
  NO_DATA: "#78818b",
};

const SEVERITY_BORDER: Record<string, string> = {
  CRITICAL: "#633c34",
  WARNING: "#4a3c1a",
  INFO: "#1e3a4a",
};
const SEVERITY_BG: Record<string, string> = {
  CRITICAL: "#2a1515",
  WARNING: "#2a2010",
  INFO: "#0f1f2a",
};
const SEVERITY_TONE: Record<string, string> = {
  CRITICAL: "red",
  WARNING: "amber",
  INFO: "blue",
};

function OutcomeBanner({ outcome, safeUsers, breakUsers }: {
  outcome: string;
  safeUsers: number | null;
  breakUsers: number | null;
}) {
  type BannerDef = { icon: string; text: string; detail?: string; border: string; bg: string; color: string };
  const banners: Record<string, BannerDef> = {
    BREAKING_POINT_FOUND: {
      icon: "⚠",
      text: `Breaking point: ${breakUsers} users.`,
      detail: safeUsers != null ? `Safe up to ${safeUsers} users.` : undefined,
      border: "#633c34", bg: "#301f1d", color: "#d98875",
    },
    FAILS_AT_START: {
      icon: "✗",
      text: `Failed from the first step (${breakUsers} users).`,
      border: "#633c34", bg: "#301f1d", color: "#e05252",
    },
    NO_BREAK_WITHIN_LIMIT: {
      icon: "✓",
      text: "No breaking point found within the tested range.",
      border: "#345348", bg: "#1e2b27", color: "#87c7aa",
    },
    UNCONFIRMED_BREAK: {
      icon: "~",
      text: "Break unconfirmed — run ended before enough consecutive failures.",
      border: "#4a3c1a", bg: "#2a2010", color: "#F2B84B",
    },
    CANCELLED: {
      icon: "·",
      text: "Run was cancelled. Results reflect completed steps only.",
      border: "#2a3037", bg: "#181d22", color: "#78818b",
    },
    INSUFFICIENT_DATA: {
      icon: "·",
      text: "No step collected enough data to evaluate.",
      border: "#2a3037", bg: "#181d22", color: "#78818b",
    },
  };
  const b = banners[outcome];
  if (!b) return null;
  return (
    <div style={{
      display: "flex", alignItems: "flex-start", gap: 12, padding: "12px 16px", marginBottom: 16,
      border: `1px solid ${b.border}`, background: b.bg, borderRadius: 4,
    }}>
      <span style={{ fontSize: 18, marginTop: 1 }}>{b.icon}</span>
      <div>
        <strong style={{ display: "block", fontSize: 13, color: b.color }}>{b.text}</strong>
        {b.detail && <span style={{ display: "block", fontSize: 12, color: "#8b928e", marginTop: 2 }}>{b.detail}</span>}
      </div>
    </div>
  );
}

export default function Report() {
  const { id } = useParams<{ id: string }>();
  const [, navigate] = useLocation();
  const [model, setModel] = useState<ReportModel | null>(null);
  const [error, setError] = useState<{ status: number; message: string } | null>(null);
  const [loading, setLoading] = useState(true);
  const [copied, setCopied] = useState(false);
  const [openFindings, setOpenFindings] = useState<Set<string>>(new Set());

  useEffect(() => {
    if (!id) return;
    setLoading(true);
    setError(null);
    setModel(null);
    api.getReport(id)
      .then(m => { setModel(m); setLoading(false); })
      .catch(e => {
        setLoading(false);
        if (e instanceof ApiError) setError({ status: e.status, message: e.message });
        else setError({ status: 0, message: String(e) });
      });
  }, [id]);

  async function downloadJson() {
    if (!model || !id) return;
    const blob = new Blob([JSON.stringify(model, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `report-${id}.json`;
    a.click();
    URL.revokeObjectURL(url);
  }

  async function copyMarkdown() {
    if (!id) return;
    try {
      const res = await fetch(api.reportMdUrl(id));
      if (!res.ok) throw new Error(res.statusText);
      const text = await res.text();
      await navigator.clipboard.writeText(text);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch { /* silent — clipboard may be blocked */ }
  }

  function toggleFinding(findingId: string) {
    setOpenFindings(prev => {
      const next = new Set(prev);
      if (next.has(findingId)) next.delete(findingId);
      else next.add(findingId);
      return next;
    });
  }

  if (loading) {
    return (
      <Layout>
        <div className="page">
          <div style={{ padding: "4rem 0", textAlign: "center", color: "#78818b" }}>Loading report…</div>
        </div>
      </Layout>
    );
  }

  if (error) {
    return (
      <Layout>
        <div className="page">
          <button className="text-link" onClick={() => navigate(`/runs/${id}`)} style={{ marginBottom: "1.5rem", display: "inline-block" }}>
            ← Back to run
          </button>
          <div className="guardrail" style={{ borderColor: error.status === 404 ? "#2a3037" : "#633c34" }}>
            <strong>
              {error.status === 404 ? "Run not found." :
               error.status === 409 ? "Report not ready." :
               "Failed to load report."}
            </strong>
            <span>
              {error.status === 409
                ? <>Report is available once the run finishes. <button className="text-link" onClick={() => navigate(`/runs/${id}`)}>Back to run</button></>
                : error.message}
            </span>
          </div>
        </div>
      </Layout>
    );
  }

  if (!model) return null;

  const kn = model.keyNumbers;
  const isStepRun = model.stepReport !== null;

  return (
    <Layout>
      <div className="page">
        {/* Back link */}
        <button className="text-link" onClick={() => navigate(`/runs/${id}`)} style={{ marginBottom: "1rem", display: "inline-block" }}>
          ← Back to run
        </button>

        {/* Header */}
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> EVIDENCE REPORT</div>
            <h1>{model.runName}</h1>
            <p className="lede">
              {fmtDate(model.generatedAt)} · schema v{model.schemaVersion} · rules v{model.ruleSetVersion}
            </p>
          </div>
          <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
            <Status tone={model.status === "COMPLETED" ? "green" : model.status === "FAILED" || model.status === "CANCELLED" ? "red" : "amber"}>
              {model.status.toLowerCase()}
            </Status>
            {model.verdict && (
              <Status tone={model.verdict === "PASS" ? "green" : model.verdict === "FAIL" ? "red" : "amber"}>
                {model.verdict}
              </Status>
            )}
          </div>
        </div>

        {/* Partial / no-SLO banners */}
        {model.partial && (
          <div className="guardrail" style={{ borderColor: "#4a3c1a", marginBottom: "1rem" }}>
            <strong>Incomplete run</strong>
            <span>This run did not complete normally. Numbers and findings reflect only the data that was collected.</span>
          </div>
        )}
        {model.verdict === null && (
          <div style={{ padding: "8px 12px", background: "#181d22", border: "1px solid #2a3037", borderRadius: 4, marginBottom: "1rem", color: "#78818b", fontSize: 13 }}>
            No SLO was set for this run.
          </div>
        )}

        {/* Action bar */}
        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", marginBottom: "1.5rem" }}>
          <Button className="ghost-button" onClick={downloadJson} style={{ display: "flex", alignItems: "center", gap: 6 }}>
            <FileDown size={13} /> Download JSON
          </Button>
          <a href={api.reportHtmlDownloadUrl(id!)} download={`report-${id}.html`}>
            <Button className="ghost-button" style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <FileText size={13} /> Download HTML
            </Button>
          </a>
          <Button className="ghost-button" onClick={copyMarkdown} style={{ display: "flex", alignItems: "center", gap: 6 }}>
            {copied ? <Check size={13} style={{ color: "#4ade80" }} /> : <Copy size={13} />}
            {copied ? "Copied!" : "Copy Markdown"}
          </Button>
          <Button className="ghost-button" onClick={() => window.print()} style={{ display: "flex", alignItems: "center", gap: 6 }}>
            <Printer size={13} /> Print
          </Button>
        </div>

        {/* Step outcome banner */}
        {isStepRun && model.stepReport && (
          <OutcomeBanner
            outcome={model.stepReport.outcome}
            safeUsers={model.stepReport.safeUsers}
            breakUsers={model.stepReport.breakUsers}
          />
        )}

        {/* SLO Verdict */}
        {model.sloRules && model.sloRules.length > 0 && (
          <section className="panel" style={{ marginBottom: "1.5rem" }}>
            <div className="panel-head">
              <div>
                <p className="eyebrow">SLO VERDICT</p>
                <div style={{ display: "flex", alignItems: "center", gap: 10, marginTop: 4 }}>
                  {model.verdict
                    ? <Status tone={model.verdict === "PASS" ? "green" : model.verdict === "FAIL" ? "red" : "amber"}>{model.verdict}</Status>
                    : <span style={{ color: "#78818b", fontSize: 13 }}>No verdict</span>}
                </div>
              </div>
            </div>
            <div style={{ padding: "0 14px 12px" }}>
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr 1fr 80px", gap: 8, padding: "8px 0 4px", fontSize: 11, color: "#78818b", textTransform: "uppercase", letterSpacing: "0.08em", borderBottom: "1px solid #1d2228" }}>
                <span>Rule</span><span>Limit</span><span>Measured</span><span>Margin</span><span>Result</span>
              </div>
              {model.sloRules.map(r => (
                <div key={r.rule} style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr 1fr 80px", gap: 8, padding: "6px 0", fontSize: 12, borderBottom: "1px solid #12171b" }}>
                  <span className="mono">{r.rule}</span>
                  <span className="mono">{r.limit} {r.unit}</span>
                  <span className="mono">{r.measured != null ? `${r.measured.toFixed(3)} ${r.unit}` : "—"}</span>
                  <span className="mono" style={{ color: r.marginPct != null && r.marginPct > 0 ? "#e05252" : "#4ade80" }}>
                    {r.marginPct != null ? `${r.marginPct > 0 ? "+" : ""}${r.marginPct.toFixed(1)}%` : "—"}
                  </span>
                  <span>
                    <Status tone={r.result === "PASS" ? "green" : r.result === "FAIL" ? "red" : "amber"}>{r.result}</Status>
                  </span>
                </div>
              ))}
            </div>
          </section>
        )}

        {/* Key Numbers */}
        <div className="metrics-grid" style={{ marginBottom: "1.5rem" }}>
          <Metric label="Requests"    value={kn.requests > 0 ? String(kn.requests) : "—"}                               note="total" />
          <Metric label="Success rate" value={kn.successRate != null ? `${(kn.successRate * 100).toFixed(1)}%` : "—"}   note="2xx only"      accent="metric-green" />
          <Metric label="p50 latency" value={fmtMs(kn.p50Ms)}                                                           note="median" />
          <Metric label="p95 latency" value={fmtMs(kn.p95Ms)}                                                           note="95th pct"      accent="metric-amber" />
          <Metric label="p99 latency" value={fmtMs(kn.p99Ms)}                                                           note="99th pct" />
          <Metric label="Throughput"  value={kn.throughput != null ? `${kn.throughput.toFixed(1)} req/s` : "—"}         note="req/s" />
          <Metric label="Errors"      value={String(kn.errorCount)}                                                      note="non-2xx + network" />
          <Metric label="Duration"    value={kn.actualDurationSeconds != null ? `${kn.actualDurationSeconds}s` : "—"}   note="measured" />
        </div>

        {/* Findings */}
        {model.findings.length > 0 && (
          <section style={{ marginBottom: "1.5rem" }}>
            <p className="eyebrow" style={{ marginBottom: 10 }}>FINDINGS</p>
            {model.findings.map(f => (
              <div key={f.id} style={{
                borderLeft: `3px solid ${SEVERITY_BORDER[f.severity] ?? "#2a3037"}`,
                background: SEVERITY_BG[f.severity] ?? "#12171b",
                borderRadius: "0 4px 4px 0",
                padding: "12px 16px",
                marginBottom: 10,
              }}>
                <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 6 }}>
                  <Status tone={SEVERITY_TONE[f.severity] ?? "amber"}>{f.severity}</Status>
                  <strong style={{ fontSize: 13 }}>{f.title}</strong>
                </div>
                <p style={{ fontSize: 13, color: "#b6bebd", margin: 0 }}>{f.statement}</p>
                {f.evidence.length > 0 && (
                  <div style={{ marginTop: 10 }}>
                    <button className="text-link" onClick={() => toggleFinding(f.id)} style={{ fontSize: 12 }}>
                      {openFindings.has(f.id) ? "▼ Hide evidence" : "▶ Evidence"}
                    </button>
                    {openFindings.has(f.id) && (
                      <div style={{ marginTop: 8 }}>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 80px", gap: 6, padding: "6px 0 4px", fontSize: 10, color: "#78818b", textTransform: "uppercase", letterSpacing: "0.08em", borderBottom: "1px solid #1d2228" }}>
                          <span>Label</span><span>Value</span><span>Unit</span>
                        </div>
                        {f.evidence.map((ev, i) => (
                          <div key={i} style={{ display: "grid", gridTemplateColumns: "1fr 1fr 80px", gap: 6, padding: "5px 0", fontSize: 12, borderBottom: "1px solid #12171b" }}>
                            <span style={{ color: "#78818b" }}>{ev.label}</span>
                            <span className="mono">{ev.value}</span>
                            <span className="mono" style={{ color: "#78818b" }}>{ev.unit}</span>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                )}
              </div>
            ))}
          </section>
        )}

        {/* Charts note */}
        <section className="panel" style={{ marginBottom: "1.5rem", padding: "14px 16px" }}>
          <p className="eyebrow" style={{ marginBottom: 6 }}>CHARTS</p>
          <p style={{ fontSize: 13, color: "#78818b", margin: 0 }}>
            Per-second latency and throughput charts are available in the HTML export.{" "}
            <a href={api.reportHtmlDownloadUrl(id!)} download={`report-${id}.html`} style={{ color: "#75A9C9" }}>
              Download HTML report
            </a>{" "}
            to view or print charts offline.
          </p>
        </section>

        {/* Error Breakdown */}
        {model.errorBreakdown.total > 0 && (
          <section className="panel" style={{ marginBottom: "1.5rem" }}>
            <div className="panel-head">
              <div><p className="eyebrow">ERROR BREAKDOWN</p></div>
            </div>
            <div style={{ padding: "0 14px 12px" }}>
              {model.errorBreakdown.firstErrorAtSecond != null && (
                <p style={{ fontSize: 12, color: "#F2B84B", marginBottom: 10 }}>
                  First error at second {model.errorBreakdown.firstErrorAtSecond}
                  {model.errorBreakdown.usersAtFirstError != null
                    ? ` with ${model.errorBreakdown.usersAtFirstError} active users.`
                    : "."}
                </p>
              )}
              <div style={{ display: "grid", gridTemplateColumns: "1fr 80px 100px", gap: 8, padding: "6px 0 4px", fontSize: 11, color: "#78818b", textTransform: "uppercase", letterSpacing: "0.08em", borderBottom: "1px solid #1d2228" }}>
                <span>Error type</span><span>Count</span><span>% of errors</span>
              </div>
              {([
                { label: "4xx client errors",  count: model.errorBreakdown.errors4xx },
                { label: "5xx server errors",  count: model.errorBreakdown.errors5xx },
                { label: "Network failures",   count: model.errorBreakdown.errorsNetwork },
                { label: "Total",              count: model.errorBreakdown.total, bold: true },
              ] as { label: string; count: number; bold?: boolean }[]).map(row => (
                <div key={row.label} style={{ display: "grid", gridTemplateColumns: "1fr 80px 100px", gap: 8, padding: "6px 0", fontSize: 12, borderBottom: "1px solid #12171b", fontWeight: row.bold ? 600 : undefined }}>
                  <span style={{ color: row.bold ? "#b6bebd" : "#78818b" }}>{row.label}</span>
                  <span className="mono">{row.count}</span>
                  <span className="mono" style={{ color: "#78818b" }}>
                    {model.errorBreakdown.total > 0 ? `${((row.count / model.errorBreakdown.total) * 100).toFixed(1)}%` : "—"}
                  </span>
                </div>
              ))}
            </div>
          </section>
        )}

        {/* Step Table */}
        {model.stepReport && model.stepReport.steps.length > 0 && (
          <section className="panel" style={{ marginBottom: "1.5rem" }}>
            <div className="panel-head">
              <div><p className="eyebrow">STEP RESULTS</p></div>
            </div>
            <div style={{ padding: "0 14px 12px" }}>
              <div style={{ display: "grid", gridTemplateColumns: "60px 70px 90px 90px 100px 100px", gap: 8, padding: "8px 0 4px", fontSize: 10, color: "#69747d", textTransform: "uppercase", letterSpacing: "0.08em", borderBottom: "1px solid #2b3339", fontFamily: "IBM Plex Mono, monospace" }}>
                <span>Step</span><span>VUs</span><span>Verdict</span><span>Requests</span><span>p95 (ms)</span><span>Error rate</span>
              </div>
              {model.stepReport.steps.map(s => (
                <div key={s.stepIndex} style={{ display: "grid", gridTemplateColumns: "60px 70px 90px 90px 100px 100px", gap: 8, padding: "9px 0", fontSize: 12, borderBottom: "1px solid #272f36", color: "#b6bebd", alignItems: "start" }}>
                  <span style={{ fontFamily: "IBM Plex Mono, monospace", color: "#78818b" }}>#{s.stepIndex + 1}</span>
                  <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{s.users}</span>
                  <span>
                    <span style={{ color: STEP_VERDICT_COLOR[s.verdict], fontFamily: "IBM Plex Mono, monospace", fontSize: 11 }}>{s.verdict}</span>
                    {s.machineReason && <small style={{ display: "block", color: "#78818b", fontSize: 10 }}>{s.machineReason}</small>}
                  </span>
                  <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{s.requests}</span>
                  <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{s.p95Ms != null ? s.p95Ms.toFixed(1) : "—"}</span>
                  <span style={{ fontFamily: "IBM Plex Mono, monospace" }}>{s.errorRate != null ? `${(s.errorRate * 100).toFixed(2)}%` : "—"}</span>
                </div>
              ))}
            </div>
          </section>
        )}

        {/* How This Was Tested */}
        {model.testConfig && (
          <section className="panel" style={{ marginBottom: "1.5rem" }}>
            <div className="panel-head">
              <div><p className="eyebrow">HOW THIS WAS TESTED</p></div>
            </div>
            <div style={{ padding: "0 14px 12px" }}>
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "6px 24px" }}>
                {([
                  ["Target",     model.testConfig.target],
                  ["Method",     model.testConfig.method],
                  ["Pattern",    model.testConfig.pattern.toLowerCase().replace("_", "-")],
                  ["Users",      model.testConfig.users],
                  ["Duration",   model.testConfig.durationSeconds != null ? `${model.testConfig.durationSeconds}s` : "—"],
                  ["Think time", `${model.testConfig.thinkTimeMs} ms`],
                ] as [string, string][]).map(([k, v]) => (
                  <div key={k} style={{ display: "flex", gap: 10, fontSize: 12, padding: "5px 0", borderBottom: "1px solid #12171b" }}>
                    <span style={{ color: "#78818b", minWidth: 80 }}>{k}</span>
                    <span className="mono" style={{ wordBreak: "break-all" }}>{v}</span>
                  </div>
                ))}
              </div>
              {model.testConfig.headerNames.length > 0 && (
                <p style={{ fontSize: 12, color: "#78818b", marginTop: 10 }}>
                  Custom headers: {model.testConfig.headerNames.join(", ")}
                </p>
              )}
              <p style={{ fontSize: 11, color: "#4a5055", marginTop: 10 }}>
                Header names only are shown. Values that could contain credentials are not included in this export.
              </p>
            </div>
          </section>
        )}

        {/* Limits */}
        {model.limits.length > 0 && (
          <section className="panel" style={{ marginBottom: "1.5rem" }}>
            <div className="panel-head">
              <div><p className="eyebrow">LIMITS OF THIS REPORT</p></div>
            </div>
            <ul style={{ padding: "0 14px 12px 28px", margin: 0, fontSize: 13, color: "#78818b", lineHeight: 1.8 }}>
              {model.limits.map(l => <li key={l.id}>{l.text}</li>)}
            </ul>
          </section>
        )}
      </div>
    </Layout>
  );
}

export function ReportIndex() {
  const { runs, apiDown } = useRuns();
  const [, navigate] = useLocation();

  const finished = runs.find(r =>
    r.status === "COMPLETED" || r.status === "FAILED" || r.status === "CANCELLED"
  );

  useEffect(() => {
    if (finished) navigate(`/runs/${finished.id}/report`, { replace: true });
  }, [finished?.id]);

  if (finished) return null;

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> EVIDENCE REPORT</div>
            <h1>
              {apiDown ? "Could not connect to server" :
               runs.length === 0 ? "Loading…" :
               "No finished runs yet"}
            </h1>
            <p className="lede">
              {!apiDown && runs.length > 0
                ? "Run a confirmed load test to generate a report from actual responses."
                : ""}
            </p>
          </div>
        </div>
      </div>
    </Layout>
  );
}
