import { useEffect, useRef, useState } from "react";
import { useLocation } from "wouter";
import { Plus, Play, ShieldCheck, Trash2, Globe, FlaskConical } from "lucide-react";
import { toast } from "sonner";
import { Area, AreaChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { api, ApiError } from "@/lib/api";
import type { PatternKey, PreviewPoint, SloProfile } from "@/types";

// ── constants ────────────────────────────────────────────────────────────────

const DEMO_PRESETS = [
  { label: "Checkout (baseline ~80ms)",          url: "http://localhost:8081/api/checkout" },
  { label: "N+1 queries (~640ms)",               url: "http://localhost:8081/api/n-plus-one" },
  { label: "Slow external (~180ms)",             url: "http://localhost:8081/api/slow-external" },
  { label: "Inefficient processing (~240ms)",    url: "http://localhost:8081/api/inefficient" },
  { label: "Pool exhaustion (503, ~400ms)",      url: "http://localhost:8081/api/pool-exhaustion" },
  { label: "Capacity-limited (503 at >60 VUs)",  url: "http://localhost:8081/api/capacity" },
];

const FORBIDDEN_HEADERS = new Set(["host", "content-length", "connection"]);

const PATTERNS: { key: PatternKey; label: string; desc: string }[] = [
  { key: "BASELINE", label: "Baseline",  desc: "All users start at second 0 and stay until the end." },
  { key: "RAMP_UP",  label: "Ramp-up",   desc: "Users join evenly during the first half; everyone stays." },
  { key: "SPIKE",    label: "Spike",     desc: "10% steady crowd → 100% burst (40–70%) → 10% recovery." },
];

type HeaderRow = { id: string; name: string; value: string };
type Mode = "load" | "step";

// Deferred select-all — onFocus alone can fire before the browser commits cursor
// position, causing the selection to get lost. setTimeout(0) queues it after render.
function selectAll(e: React.FocusEvent<HTMLInputElement> | React.MouseEvent<HTMLInputElement>) {
  const t = e.currentTarget;
  setTimeout(() => t.select(), 0);
}

function hostHint(url: string): string {
  try {
    const u = new URL(url);
    const isLoopback = u.hostname === "localhost" || u.hostname === "127.0.0.1";
    if (!isLoopback) return `→ ${u.hostname}`;
    const port = u.port || "80";
    if (port === "8081") return "→ demo-service:8081 inside Docker";
    return `→ host.docker.internal:${port} required inside Docker`;
  } catch {
    return "";
  }
}

function isBodyMethod(method: string) {
  return ["POST", "PUT", "PATCH"].includes(method);
}

function computeStepCount(startUsers: number, stepUsers: number, maxUsers: number): number {
  if (startUsers >= maxUsers) return 1;
  return 1 + Math.ceil((maxUsers - startUsers) / stepUsers);
}

// ── component ────────────────────────────────────────────────────────────────

export default function Configure() {
  const [, navigate] = useLocation();
  const [mode, setMode] = useState<Mode>("load");

  // ── load test state ────────────────────────────────────────────────────────
  const [url, setUrl]           = useState("http://localhost:8081/api/checkout");
  const [method, setMethod]     = useState("GET");
  const [headers, setHeaders]   = useState<HeaderRow[]>([]);
  const [body, setBody]         = useState("");
  const [users, setUsers]       = useState(5);
  const [duration, setDuration] = useState(30);
  const [thinkMs, setThinkMs]   = useState(0);
  const [pattern, setPattern]   = useState<PatternKey>("BASELINE");
  const [preview, setPreview]   = useState<PreviewPoint[]>([]);
  const [busy, setBusy]         = useState(false);
  const [urlMode, setUrlMode]   = useState<"demo" | "custom">("demo");
  const [skipTls, setSkipTls]   = useState(false);

  // ── step plan state ────────────────────────────────────────────────────────
  const [stepStartUsers,     setStepStartUsers]     = useState(10);
  const [stepStepUsers,      setStepStepUsers]      = useState(10);
  const [stepMaxUsers,       setStepMaxUsers]       = useState(100);
  const [stepDurationSec,    setStepDurationSec]    = useState(15);
  const [stepWarmupSec,      setStepWarmupSec]      = useState(3);
  const [sloP95Ms,           setSloP95Ms]           = useState(200);
  const [sloErrorRate,       setSloErrorRate]       = useState(5);
  const [minRequestsPerStep, setMinRequestsPerStep] = useState(50);
  const [confirmSteps,       setConfirmSteps]       = useState(2);
  const [stepThinkMs,        setStepThinkMs]        = useState(0);

  // ── load-test SLO state ────────────────────────────────────────────────────
  const [sloMode,           setSloMode]           = useState<"none" | "profile" | "custom">("none");
  const [sloProfiles,       setSloProfiles]       = useState<SloProfile[]>([]);
  const [sloProfileId,      setSloProfileId]      = useState("");
  const [sloCustomP95,      setSloCustomP95]      = useState("");
  const [sloCustomP99,      setSloCustomP99]      = useState("");
  const [sloCustomErrPct,   setSloCustomErrPct]   = useState("");
  const [sloCustomThru,     setSloCustomThru]     = useState("");
  const [sloCustomMinReq,   setSloCustomMinReq]   = useState("50");

  const previewTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);

  // Load SLO profiles once
  useEffect(() => {
    api.getSloProfiles().then(setSloProfiles).catch(() => {});
  }, []);

  // Pre-fill from re-run button (load mode only)
  useEffect(() => {
    const raw = sessionStorage.getItem("pulseforge_prefill");
    if (!raw) return;
    sessionStorage.removeItem("pulseforge_prefill");
    try {
      const fill = JSON.parse(raw);
      if (fill.url)      setUrl(fill.url);
      if (fill.method)   setMethod(fill.method);
      if (fill.users)    setUsers(fill.users);
      if (fill.duration) setDuration(fill.duration);
      if (fill.pattern)  setPattern(fill.pattern as PatternKey);
      if (fill.thinkMs)  setThinkMs(fill.thinkMs);
    } catch {}
  }, []);

  // Debounced preview fetch (load mode)
  useEffect(() => {
    if (mode !== "load") return;
    clearTimeout(previewTimer.current);
    previewTimer.current = setTimeout(() => {
      const effectiveUsers = Math.max(1, users);
      const effectiveDuration = Math.max(1, duration);
      api.getPatternPreview(pattern, effectiveUsers, effectiveDuration)
        .then(setPreview)
        .catch(() => setPreview([]));
    }, 350);
    return () => clearTimeout(previewTimer.current);
  }, [pattern, users, duration, mode]);

  function addHeader() {
    setHeaders(h => [...h, { id: crypto.randomUUID(), name: "", value: "" }]);
  }
  function removeHeader(id: string) {
    setHeaders(h => h.filter(r => r.id !== id));
  }
  function updateHeader(id: string, field: "name" | "value", val: string) {
    setHeaders(h => h.map(r => r.id === id ? { ...r, [field]: val } : r));
  }
  function forbiddenHeaderName(): string | null {
    for (const row of headers) {
      if (FORBIDDEN_HEADERS.has(row.name.toLowerCase())) return row.name;
    }
    return null;
  }
  function bodyJsonWarning(): boolean {
    if (!isBodyMethod(method) || !body.trim()) return false;
    try { JSON.parse(body); return false; } catch { return true; }
  }

  const rpsHint = thinkMs > 0 ? Math.round(1000 / thinkMs) : null;

  // ── step derived values ────────────────────────────────────────────────────
  const measureSec    = stepDurationSec - stepWarmupSec;
  const stepCount     = computeStepCount(stepStartUsers, stepStepUsers, stepMaxUsers);
  const totalDuration = stepCount * stepDurationSec;
  const stepInvalid   = sloErrorRate <= 0 || sloP95Ms <= 0 || measureSec < 2 || totalDuration > 600 || stepWarmupSec < 0;

  // ── submit handlers ────────────────────────────────────────────────────────

  async function start() {
    const badHeader = forbiddenHeaderName();
    if (badHeader) { toast.error(`Header "${badHeader}" is not allowed`); return; }
    setBusy(true);
    try {
      const headersMap: Record<string, string> = { "x-test-source": "pulseforge" };
      headers.filter(r => r.name.trim()).forEach(r => { headersMap[r.name.trim()] = r.value; });
      const sloPayload: Record<string, unknown> = {};
      if (sloMode === "profile" && sloProfileId) {
        sloPayload.sloProfileId = sloProfileId;
      } else if (sloMode === "custom") {
        if (sloCustomP95)    sloPayload.sloP95Ms = parseFloat(sloCustomP95);
        if (sloCustomP99)    sloPayload.sloP99Ms = parseFloat(sloCustomP99);
        if (sloCustomErrPct) sloPayload.sloMaxErrorRate = parseFloat(sloCustomErrPct) / 100;
        if (sloCustomThru)   sloPayload.sloMinThroughput = parseFloat(sloCustomThru);
        if (sloCustomMinReq) sloPayload.sloMinRequests = parseInt(sloCustomMinReq);
      }
      const created = await api.createRun({
        name: `${pattern.toLowerCase()} / ${url}`,
        url, method, users, durationSeconds: duration,
        pattern, thinkTimeMs: thinkMs,
        headers: headersMap,
        body: isBodyMethod(method) ? body : "",
        skipTlsVerification: urlMode === "custom" && skipTls,
        ...sloPayload,
      } as Parameters<typeof api.createRun>[0]);
      await api.startRun(created.id);
      toast.success("Test started", { description: `${users} VUs · ${duration}s · ${pattern.toLowerCase()}` });
      navigate(`/runs/${created.id}`);
    } catch (e) {
      if (e instanceof ApiError) toast.error("Could not start test", { description: e.message });
      else toast.error("API unreachable", { description: "Check that the backend is running on port 8080." });
    } finally {
      setBusy(false);
    }
  }

  async function startStep() {
    const badHeader = forbiddenHeaderName();
    if (badHeader) { toast.error(`Header "${badHeader}" is not allowed`); return; }
    setBusy(true);
    try {
      const headersMap: Record<string, string> = { "x-test-source": "pulseforge" };
      headers.filter(r => r.name.trim()).forEach(r => { headersMap[r.name.trim()] = r.value; });
      const created = await api.createRun({
        name: (() => { try { return `${method} ${new URL(url).pathname} · ${stepStartUsers}→${stepMaxUsers} VUs`; } catch { return `${method} ${url} · ${stepStartUsers}→${stepMaxUsers} VUs`; } })(),
        skipTlsVerification: urlMode === "custom" && skipTls,
        url, method,
        users: stepMaxUsers,
        durationSeconds: totalDuration,
        pattern: "BASELINE",
        thinkTimeMs: stepThinkMs,
        headers: headersMap,
        body: isBodyMethod(method) ? body : "",
        stepPlan: {
          startUsers: stepStartUsers,
          stepUsers: stepStepUsers,
          stepDurationSec,
          warmupSec: stepWarmupSec,
          maxUsers: stepMaxUsers,
          sloP95Ms,
          sloMaxErrorRate: sloErrorRate / 100,
          minRequestsPerStep,
          confirmSteps,
          thinkTimeMs: stepThinkMs,
        },
      });
      await api.startRun(created.id);
      toast.success("Breaking-point run started", {
        description: `${stepCount} steps · ${stepStartUsers}→${stepMaxUsers} VUs · ~${totalDuration}s`,
      });
      navigate(`/runs/${created.id}`);
    } catch (e) {
      if (e instanceof ApiError) toast.error("Could not start run", { description: e.message });
      else toast.error("API unreachable", { description: "Check that the backend is running on port 8080." });
    } finally {
      setBusy(false);
    }
  }

  // ── render ────────────────────────────────────────────────────────────────

  return (
    <Layout>
      <div className="page narrow-page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> TEST CONFIGURATION</div>
            <h1>Define a load test</h1>
            <p className="lede">Every field changes what the worker does. The confirm box shows the exact target before anything is sent.</p>
          </div>
          <Status tone="blue">guardrails active</Status>
        </div>

        {/* ── mode toggle ── */}
        <div className="pattern-tabs" style={{ gridTemplateColumns: "1fr 1fr", marginBottom: 0 }}>
          <button className={mode === "load" ? "pattern-active" : ""} onClick={() => setMode("load")}>
            <span className="pattern-radio" />
            <strong>Load test</strong>
            <small>Fixed users and duration with a crowd shape (baseline, ramp-up, spike).</small>
          </button>
          <button className={mode === "step" ? "pattern-active" : ""} onClick={() => setMode("step")}>
            <span className="pattern-radio" />
            <strong>Breaking-point finder</strong>
            <small>Staircase — step up VUs until your SLO is violated N times in a row.</small>
          </button>
        </div>

        {/* ── request ── */}
        <section className="panel form-panel">
          <div className="panel-head">
            <div><p className="eyebrow">REQUEST</p><h2>Target</h2></div>
            {/* Demo / Custom toggle */}
            <div style={{ display: "flex", gap: 6 }}>
              <button
                onClick={() => { setUrlMode("demo"); setUrl(DEMO_PRESETS[0].url); setSkipTls(false); }}
                style={{
                  display: "flex", alignItems: "center", gap: 6, padding: "5px 12px",
                  borderRadius: 6, border: "1px solid",
                  borderColor: urlMode === "demo" ? "#F2B84B" : "#2a3037",
                  background: urlMode === "demo" ? "#2a1f07" : "transparent",
                  color: urlMode === "demo" ? "#F2B84B" : "#78818b",
                  cursor: "pointer", fontSize: 12, fontWeight: 600,
                }}
              >
                <FlaskConical size={13} /> Demo
              </button>
              <button
                onClick={() => { setUrlMode("custom"); setUrl(""); setSkipTls(false); }}
                style={{
                  display: "flex", alignItems: "center", gap: 6, padding: "5px 12px",
                  borderRadius: 6, border: "1px solid",
                  borderColor: urlMode === "custom" ? "#60a5fa" : "#2a3037",
                  background: urlMode === "custom" ? "#0c1a2e" : "transparent",
                  color: urlMode === "custom" ? "#60a5fa" : "#78818b",
                  cursor: "pointer", fontSize: 12, fontWeight: 600,
                }}
              >
                <Globe size={13} /> Custom URL
              </button>
            </div>
          </div>

          {urlMode === "demo" ? (
            <label>
              Demo endpoint
              <select value={url} onChange={e => setUrl(e.target.value)}>
                {DEMO_PRESETS.map(p => (
                  <option key={p.url} value={p.url}>{p.label}</option>
                ))}
              </select>
              <small className="muted" style={{ marginTop: 4, display: "block" }}>{hostHint(url)}</small>
            </label>
          ) : (
            <>
              <label>
                Endpoint URL
                <Input value={url} onChange={e => setUrl(e.target.value)} placeholder="https://api.yoursite.com/endpoint" />
                {url && <small className="muted" style={{ marginTop: 4, display: "block" }}>{hostHint(url)}</small>}
              </label>
              {url.startsWith("https://") && (
                <label style={{ flexDirection: "row", alignItems: "center", gap: 8, cursor: "pointer" }}>
                  <input type="checkbox" checked={skipTls} onChange={e => setSkipTls(e.target.checked)}
                    style={{ width: 15, height: 15, accentColor: "#F2B84B" }} />
                  <span style={{ fontSize: 13 }}>
                    Skip TLS verification
                    <small className="muted" style={{ display: "block", fontWeight: 400 }}>
                      For self-signed certs on dev/staging — unsafe on production.
                    </small>
                  </span>
                </label>
              )}
            </>
          )}

          {mode === "load" && (
            <div className="form-row three">
              <label>
                Method
                <select value={method} onChange={e => setMethod(e.target.value)}>
                  {["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD"].map(m => <option key={m}>{m}</option>)}
                </select>
              </label>
              <label>
                Virtual users
                <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
                  <input type="range" min={1} max={500} value={users} onChange={e => setUsers(Number(e.target.value))} style={{ flex: 1 }} />
                  <Input type="number" value={users} min={1} max={500} onFocus={selectAll} onClick={selectAll} onChange={e => setUsers(Number(e.target.value))} style={{ width: 72 }} />
                </div>
              </label>
              <label>
                Duration (s)
                <Input type="number" value={duration} min={1} max={600} onFocus={selectAll} onClick={selectAll} onChange={e => setDuration(Number(e.target.value))} />
              </label>
            </div>
          )}

          {mode === "step" && (
            <label>
              Method
              <select value={method} onChange={e => setMethod(e.target.value)} style={{ maxWidth: 180 }}>
                {["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD"].map(m => <option key={m}>{m}</option>)}
              </select>
            </label>
          )}

          {/* ── headers ── */}
          <div>
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 6 }}>
              <span className="eyebrow">HEADERS</span>
              <button className="text-link" onClick={addHeader}><Plus size={13} /> Add header</button>
            </div>
            {headers.map(row => (
              <div key={row.id} className="form-row with-action" style={{ marginBottom: 4 }}>
                <Input placeholder="Name" value={row.name} onChange={e => updateHeader(row.id, "name", e.target.value)}
                  style={{ borderColor: FORBIDDEN_HEADERS.has(row.name.toLowerCase()) ? "#e05252" : undefined }} />
                <Input placeholder="Value" value={row.value} onChange={e => updateHeader(row.id, "value", e.target.value)} />
                <button onClick={() => removeHeader(row.id)} style={{ color: "#78818b", background: "none", border: "none", cursor: "pointer" }}>
                  <Trash2 size={15} />
                </button>
              </div>
            ))}
            {forbiddenHeaderName() && (
              <p style={{ color: "#e05252", fontSize: 12, marginTop: 4 }}>"{forbiddenHeaderName()}" is a restricted header and will be rejected.</p>
            )}
          </div>

          {/* ── body ── */}
          {isBodyMethod(method) && (
            <label>
              Body
              <textarea value={body} onChange={e => setBody(e.target.value)} placeholder='{"key": "value"}' rows={4}
                style={{ fontFamily: "monospace", fontSize: 13 }} />
              {bodyJsonWarning() && <small style={{ color: "#F2B84B" }}>Body does not look like valid JSON.</small>}
            </label>
          )}

          {/* ── think time (load mode) ── */}
          {mode === "load" && (
            <label>
              Think time (ms between requests)
              <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
                <input type="range" min={0} max={5000} step={50} value={thinkMs} onChange={e => setThinkMs(Number(e.target.value))} style={{ flex: 1 }} />
                <Input type="number" value={thinkMs} min={0} max={5000} onFocus={selectAll} onClick={selectAll} onChange={e => setThinkMs(Number(e.target.value))} style={{ width: 88 }} />
              </div>
              {rpsHint !== null && thinkMs > 0 && <small className="muted">≈ {rpsHint} req/s max per user</small>}
            </label>
          )}
        </section>

        {/* ── load pattern (load mode) ── */}
        {mode === "load" && (
          <section className="panel form-panel">
            <div className="panel-head">
              <div><p className="eyebrow">LOAD PATTERN</p><h2>Crowd shape</h2></div>
            </div>
            <div className="pattern-tabs">
              {PATTERNS.map(p => (
                <button key={p.key} className={pattern === p.key ? "pattern-active" : ""} onClick={() => setPattern(p.key)}>
                  <span className="pattern-radio" />
                  <strong>{p.label}</strong>
                  <small>{p.desc}</small>
                </button>
              ))}
            </div>
            {preview.length > 0 && (
              <div style={{ marginTop: 16 }}>
                <p className="eyebrow" style={{ marginBottom: 6 }}>CROWD SHAPE PREVIEW</p>
                <ResponsiveContainer width="100%" height={100}>
                  <AreaChart data={preview} margin={{ top: 4, right: 4, left: -20, bottom: 0 }}>
                    <XAxis dataKey="second" tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false} />
                    <YAxis tick={{ fill: "#78818b", fontSize: 10 }} axisLine={false} tickLine={false} />
                    <Tooltip contentStyle={{ background: "#171b20", border: "1px solid #343b43", fontSize: 12 }}
                      formatter={(v: number) => [v, "active users"]} labelFormatter={(s: number) => `second ${s}`} />
                    <Area type="stepAfter" dataKey="activeUsers" stroke="#F2B84B" fill="#F2B84B22" strokeWidth={2} dot={false} />
                  </AreaChart>
                </ResponsiveContainer>
              </div>
            )}
            {(pattern === "RAMP_UP" || pattern === "SPIKE") && users < 2 && (
              <p style={{ color: "#e05252", fontSize: 12, marginTop: 8 }}>
                {pattern === "RAMP_UP" ? "Ramp-up" : "Spike"} requires at least 2 users.
              </p>
            )}
          </section>
        )}

        {/* ── step plan (step mode) ── */}
        {mode === "step" && (
          <section className="panel form-panel">
            <div className="panel-head">
              <div><p className="eyebrow">STEP PLAN</p><h2>Breaking-point parameters</h2></div>
            </div>

            <p className="eyebrow" style={{ marginBottom: 4 }}>STAIRCASE</p>
            <div className="form-row three">
              <label>
                Start users
                <Input type="number" value={stepStartUsers} min={1} max={500}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setStepStartUsers(Number(e.target.value))} />
              </label>
              <label>
                Step size (users)
                <Input type="number" value={stepStepUsers} min={1} max={499}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setStepStepUsers(Number(e.target.value))} />
              </label>
              <label>
                Max users
                <Input type="number" value={stepMaxUsers} min={1} max={500}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setStepMaxUsers(Number(e.target.value))} />
              </label>
            </div>

            <p className="eyebrow" style={{ marginBottom: 4, marginTop: 8 }}>TIMING</p>
            <div className="form-row">
              <label>
                Step duration (s) <span style={{ color: "#78838b", fontSize: 10 }}>5–120</span>
                <Input type="number" value={stepDurationSec} min={5} max={120}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setStepDurationSec(Number(e.target.value))} />
              </label>
              <label>
                Warmup (s) <span style={{ color: "#78838b", fontSize: 10 }}>excluded from measurement</span>
                <Input type="number" value={stepWarmupSec} min={0} max={stepDurationSec - 2}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setStepWarmupSec(Number(e.target.value))} />
              </label>
            </div>

            <p className="eyebrow" style={{ marginBottom: 4, marginTop: 8 }}>SLO THRESHOLDS</p>
            <div className="form-row">
              <label>
                p95 budget (ms)
                <Input type="number" value={sloP95Ms} min={1}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setSloP95Ms(Number(e.target.value))} />
              </label>
              <label>
                Max error rate (%)
                <Input type="number" value={sloErrorRate} min={0.01} max={100} step={0.1}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setSloErrorRate(Number(e.target.value))} />
              </label>
            </div>

            <p className="eyebrow" style={{ marginBottom: 4, marginTop: 8 }}>SAMPLING</p>
            <div className="form-row three">
              <label>
                Min requests / step <span style={{ color: "#78838b", fontSize: 10 }}>≥10</span>
                <Input type="number" value={minRequestsPerStep} min={10}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setMinRequestsPerStep(Number(e.target.value))} />
              </label>
              <label>
                Confirm steps <span style={{ color: "#78838b", fontSize: 10 }}>1–3</span>
                <Input type="number" value={confirmSteps} min={1} max={3}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setConfirmSteps(Number(e.target.value))} />
              </label>
              <label>
                Think time (ms)
                <Input type="number" value={stepThinkMs} min={0} max={5000}
                  onFocus={selectAll} onClick={selectAll}
                  onChange={e => setStepThinkMs(Number(e.target.value))} />
              </label>
            </div>

            {/* computed summary */}
            <div style={{
              marginTop: 14, padding: "10px 14px",
              background: "#13181c", border: `1px solid ${totalDuration > 600 || measureSec < 2 ? "#F2B84B" : "#2a3037"}`,
              fontSize: 12, color: "#a8b0b8", fontFamily: "IBM Plex Mono, monospace",
            }}>
              <span>
                {stepCount} step{stepCount !== 1 ? "s" : ""} from {stepStartUsers} to {stepMaxUsers} VUs
                {" · "}{stepDurationSec}s per step ({stepWarmupSec}s warmup + {measureSec}s measure)
                {" · ~"}{totalDuration}s total
              </span>
              {totalDuration > 600 && (
                <span style={{ display: "block", color: "#F2B84B", marginTop: 4 }}>
                  ⚠ Total {totalDuration}s exceeds the 600s limit — reduce maxUsers, stepDurationSec, or increase stepUsers.
                </span>
              )}
              {measureSec < 2 && (
                <span style={{ display: "block", color: "#F2B84B", marginTop: 4 }}>
                  ⚠ Measurement window ({measureSec}s) is too short — warmupSec must be at least 2s less than stepDurationSec.
                </span>
              )}
            </div>
          </section>
        )}

        {/* ── SLO (load mode only) ── */}
        {mode === "load" && (
          <section className="panel form-panel">
            <div className="panel-head">
              <div><p className="eyebrow">SLO (OPTIONAL)</p><h2>Grade this run against a promise</h2></div>
            </div>
            <div className="pattern-tabs" style={{ marginBottom: 10 }}>
              <button className={sloMode === "none" ? "pattern-active" : ""} onClick={() => setSloMode("none")}>
                <span className="pattern-radio" /><strong>No SLO</strong><small>Run without grading.</small>
              </button>
              <button className={sloMode === "profile" ? "pattern-active" : ""} onClick={() => setSloMode("profile")}>
                <span className="pattern-radio" /><strong>Use profile</strong><small>Apply a saved SLO profile.</small>
              </button>
              <button className={sloMode === "custom" ? "pattern-active" : ""} onClick={() => setSloMode("custom")}>
                <span className="pattern-radio" /><strong>Custom</strong><small>Enter thresholds for this run only.</small>
              </button>
            </div>
            {sloMode === "profile" && (
              <label>
                Profile
                <select value={sloProfileId} onChange={e => setSloProfileId(e.target.value)}>
                  <option value="">Select a profile…</option>
                  {sloProfiles.map(p => <option key={p.id} value={p.id}>{p.name}{p.isDefault ? " (default)" : ""}</option>)}
                </select>
              </label>
            )}
            {sloMode === "custom" && (
              <>
                <div className="form-row three">
                  <label>p95 budget (ms)<Input type="number" value={sloCustomP95} onFocus={selectAll} onClick={selectAll} onChange={e => setSloCustomP95(e.target.value)} placeholder="300" /></label>
                  <label>p99 budget (ms)<Input type="number" value={sloCustomP99} onFocus={selectAll} onClick={selectAll} onChange={e => setSloCustomP99(e.target.value)} placeholder="optional" /></label>
                  <label>Max error rate (%)<Input type="number" value={sloCustomErrPct} onFocus={selectAll} onClick={selectAll} onChange={e => setSloCustomErrPct(e.target.value)} placeholder="5" step="0.1" /></label>
                </div>
                <div className="form-row" style={{ marginTop: 8 }}>
                  <label>Min throughput (req/s)<small className="muted" style={{ display: "block" }}>whole-run average</small><Input type="number" value={sloCustomThru} onFocus={selectAll} onClick={selectAll} onChange={e => setSloCustomThru(e.target.value)} placeholder="optional" /></label>
                  <label>Min requests<Input type="number" value={sloCustomMinReq} onFocus={selectAll} onClick={selectAll} onChange={e => setSloCustomMinReq(e.target.value)} /></label>
                </div>
              </>
            )}
          </section>
        )}

        {/* ── confirm ── */}
        <div className="confirmation">
          <div>
            <p className="eyebrow">READY TO RUN</p>
            <strong>{method} {url}</strong>
            {mode === "load" ? (
              <span>
                {users} VUs · {duration}s · {pattern.toLowerCase().replace("_", "-")}
                {thinkMs > 0 ? ` · ${thinkMs}ms think time` : ""}
                {rpsHint !== null && thinkMs > 0 ? ` · ≈${rpsHint} req/s max per user` : ""}
              </span>
            ) : (
              <span>
                {stepCount} steps · {stepStartUsers}→{stepMaxUsers} VUs · {stepDurationSec}s/step · p95≤{sloP95Ms}ms · err≤{sloErrorRate}%
              </span>
            )}
          </div>
          {mode === "load" ? (
            <Button
              className="amber-button"
              disabled={busy || (pattern !== "BASELINE" && users < 2)}
              onClick={start}
            >
              <Play size={15} fill="currentColor" /> {busy ? "Starting…" : "Confirm & run"}
            </Button>
          ) : (
            <Button
              className="amber-button"
              disabled={busy || stepInvalid}
              onClick={startStep}
            >
              <Play size={15} fill="currentColor" /> {busy ? "Starting…" : "Confirm & run"}
            </Button>
          )}
        </div>

        <div className="guardrail" style={{ marginTop: 16 }}>
          <ShieldCheck size={17} />
          <div>
            <strong>Target restrictions</strong>
            {urlMode === "demo" ? (
              <span>Demo mode: requests go to the bundled demo service inside Docker. 169.254.x.x is always blocked.</span>
            ) : (
              <span>Custom mode: any HTTP(S) URL is accepted. 169.254.x.x is always blocked. Only test sites you own or have permission to test.</span>
            )}
          </div>
        </div>
      </div>
    </Layout>
  );
}
