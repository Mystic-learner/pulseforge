import { useState } from "react";
import { useLocation } from "wouter";
import { Play, ShieldCheck } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { api, ApiError } from "@/lib/api";

const PATTERNS = [
  ["baseline", "Baseline", "Constant load for the full duration"],
  ["ramp-up", "Ramp-up", "VUs added gradually over first half"],
  ["spike", "Spike", "All VUs start immediately"],
] as const;

export default function Configure() {
  const [, navigate] = useLocation();
  const [url, setUrl] = useState("http://localhost:8081/api/checkout");
  const [method, setMethod] = useState("GET");
  const [users, setUsers] = useState(5);
  const [duration, setDuration] = useState(10);
  const [pattern, setPattern] = useState<"baseline" | "ramp-up" | "spike">("baseline");
  const [busy, setBusy] = useState(false);

  async function start() {
    setBusy(true);
    try {
      const payload = {
        name: `${pattern} / ${url}`,
        url,
        method,
        users,
        durationSeconds: duration,
        pattern,
        headers: { "x-test-source": "pulseforge" },
        body: "",
      };
      const created = await api.createRun(payload);
      await api.startRun(created.id);
      toast.success("Test started", { description: "The worker is exercising the configured endpoint." });
      navigate("/");
    } catch (e) {
      if (e instanceof ApiError) {
        toast.error("Could not start test", { description: e.message });
      } else {
        toast.error("API unreachable", { description: "Check that the backend is running on port 8080." });
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <Layout>
      <div className="page narrow-page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> TEST CONFIGURATION</div>
            <h1>Define a load test</h1>
            <p className="lede">The worker executes real HTTP requests and derives metrics from collected responses.</p>
          </div>
          <Status tone="blue">guardrails active</Status>
        </div>

        <section className="panel form-panel">
          <div className="panel-head">
            <div>
              <p className="eyebrow">TARGET</p>
              <h2>Request</h2>
            </div>
          </div>

          <label>
            Endpoint URL
            <Input value={url} onChange={e => setUrl(e.target.value)} placeholder="http://localhost:8081/api/checkout" />
          </label>

          <div className="form-row">
            <label>
              Method
              <select value={method} onChange={e => setMethod(e.target.value)}>
                {["GET", "POST", "PUT", "PATCH", "DELETE"].map(m => <option key={m}>{m}</option>)}
              </select>
            </label>
            <label>
              Virtual users
              <Input type="number" value={users} min={1} max={500} onChange={e => setUsers(Number(e.target.value))} />
            </label>
            <label>
              Duration (s)
              <Input type="number" value={duration} min={1} max={600} onChange={e => setDuration(Number(e.target.value))} />
            </label>
          </div>

          <div className="pattern-tabs">
            {PATTERNS.map(([id, name, desc]) => (
              <button key={id} className={pattern === id ? "pattern-active" : ""} onClick={() => setPattern(id)}>
                <span className="pattern-radio" />
                <strong>{name}</strong>
                <small>{desc}</small>
              </button>
            ))}
          </div>

          <div className="guardrail">
            <ShieldCheck size={17} />
            <div>
              <strong>Explicit confirmation required</strong>
              <span>Only HTTP(S) targets on localhost or demo-service are accepted by default. Metrics are empty until responses are collected.</span>
            </div>
          </div>
        </section>

        <div className="confirmation">
          <div>
            <p className="eyebrow">READY TO RUN</p>
            <strong>{pattern} · {users} VUs · {duration}s</strong>
            <span>{url}</span>
          </div>
          <Button className="amber-button" disabled={busy} onClick={start}>
            <Play size={15} fill="currentColor" /> {busy ? "Starting…" : "Confirm & run"}
          </Button>
        </div>
      </div>
    </Layout>
  );
}
