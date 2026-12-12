import { useEffect, useState } from "react";
import { Plus, Trash2, Star, Edit2 } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { api, ApiError } from "@/lib/api";
import type { SloProfile } from "@/types";

function selectAll(e: React.FocusEvent<HTMLInputElement> | React.MouseEvent<HTMLInputElement>) {
  const t = e.currentTarget; setTimeout(() => t.select(), 0);
}

function VerdictBadge({ v }: { v: string | null }) {
  if (!v) return <span style={{ color: "#78818b", fontSize: 11 }}>—</span>;
  const tone = v === "PASS" ? "green" : v === "FAIL" ? "red" : "amber";
  return <Status tone={tone}>{v}</Status>;
}

type FormState = {
  name: string; p95Ms: string; p99Ms: string; maxErrorRatePct: string;
  minThroughput: string; minRequests: string; isDefault: boolean;
};

const EMPTY: FormState = { name: "", p95Ms: "", p99Ms: "", maxErrorRatePct: "", minThroughput: "", minRequests: "50", isDefault: false };

function toNumber(s: string): number | undefined {
  const n = parseFloat(s);
  return isNaN(n) ? undefined : n;
}

export default function Slos() {
  const [profiles, setProfiles] = useState<SloProfile[]>([]);
  const [previews, setPreviews] = useState<Record<string, { runId: string; name: string; verdict: string | null; reason: string | null }[]>>({});
  const [showForm, setShowForm] = useState(false);
  const [editId, setEditId] = useState<string | null>(null);
  const [form, setForm] = useState<FormState>(EMPTY);
  const [busy, setBusy] = useState(false);
  const [deleting, setDeleting] = useState<string | null>(null);

  async function load() {
    try {
      const ps = await api.getSloProfiles();
      setProfiles(ps);
      for (const p of ps) {
        api.previewSloProfile(p.id)
          .then(rows => setPreviews(prev => ({ ...prev, [p.id]: rows })))
          .catch(() => {});
      }
    } catch {}
  }

  useEffect(() => { load(); }, []);

  function openCreate() { setEditId(null); setForm(EMPTY); setShowForm(true); }

  function openEdit(p: SloProfile) {
    setEditId(p.id);
    setForm({
      name: p.name,
      p95Ms: p.p95Ms != null ? String(p.p95Ms) : "",
      p99Ms: p.p99Ms != null ? String(p.p99Ms) : "",
      maxErrorRatePct: p.maxErrorRate != null ? String(p.maxErrorRate * 100) : "",
      minThroughput: p.minThroughput != null ? String(p.minThroughput) : "",
      minRequests: String(p.minRequests),
      isDefault: p.isDefault,
    });
    setShowForm(true);
  }

  async function save() {
    setBusy(true);
    try {
      const payload: Record<string, unknown> = {
        name: form.name.trim(),
        minRequests: parseInt(form.minRequests) || 50,
        isDefault: form.isDefault,
      };
      if (form.p95Ms) payload.p95Ms = parseFloat(form.p95Ms);
      if (form.p99Ms) payload.p99Ms = parseFloat(form.p99Ms);
      if (form.maxErrorRatePct) payload.maxErrorRate = parseFloat(form.maxErrorRatePct) / 100;
      if (form.minThroughput) payload.minThroughput = parseFloat(form.minThroughput);

      if (editId) {
        await api.updateSloProfile(editId, payload as Parameters<typeof api.updateSloProfile>[1]);
        toast.success("Profile updated");
      } else {
        await api.createSloProfile(payload as Parameters<typeof api.createSloProfile>[0]);
        toast.success("Profile created");
      }
      setShowForm(false);
      load();
    } catch (e) {
      toast.error("Could not save", { description: e instanceof ApiError ? e.message : "Unknown error" });
    } finally {
      setBusy(false);
    }
  }

  async function del(id: string, name: string) {
    if (!window.confirm(`Delete SLO profile "${name}"?`)) return;
    setDeleting(id);
    try { await api.deleteSloProfile(id); toast.success("Deleted"); load(); }
    catch (e) { toast.error("Could not delete", { description: e instanceof ApiError ? e.message : "" }); }
    finally { setDeleting(null); }
  }

  async function setDefault(id: string) {
    try { await api.setSloProfileDefault(id); toast.success("Default updated"); load(); }
    catch (e) { toast.error("Could not set default"); }
  }

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> SLO PROFILES</div>
            <h1>Service-level objectives</h1>
            <p className="lede">Named reusable promises you attach to runs. A run graded against an SLO gets an honest PASS / FAIL / NO_DATA verdict.</p>
          </div>
          <Button className="amber-button" onClick={openCreate}><Plus size={14} /> New profile</Button>
        </div>

        {showForm && (
          <section className="panel form-panel" style={{ marginBottom: "1.5rem" }}>
            <div className="panel-head">
              <div><p className="eyebrow">{editId ? "EDIT PROFILE" : "NEW PROFILE"}</p></div>
            </div>
            <label>Name <Input value={form.name} onChange={e => setForm(f => ({ ...f, name: e.target.value }))} placeholder="Checkout API" /></label>
            <div className="form-row three" style={{ marginTop: 10 }}>
              <label>p95 budget (ms)<Input type="number" value={form.p95Ms} onFocus={selectAll} onClick={selectAll} onChange={e => setForm(f => ({ ...f, p95Ms: e.target.value }))} placeholder="300" /></label>
              <label>p99 budget (ms)<Input type="number" value={form.p99Ms} onFocus={selectAll} onClick={selectAll} onChange={e => setForm(f => ({ ...f, p99Ms: e.target.value }))} placeholder="optional" /></label>
              <label>Max error rate (%)<Input type="number" value={form.maxErrorRatePct} onFocus={selectAll} onClick={selectAll} onChange={e => setForm(f => ({ ...f, maxErrorRatePct: e.target.value }))} placeholder="5" step="0.1" /></label>
            </div>
            <div className="form-row" style={{ marginTop: 8 }}>
              <label>Min throughput (req/s)<Input type="number" value={form.minThroughput} onFocus={selectAll} onClick={selectAll} onChange={e => setForm(f => ({ ...f, minThroughput: e.target.value }))} placeholder="optional — whole-run average" /></label>
              <label>Min requests (evidence)<Input type="number" value={form.minRequests} onFocus={selectAll} onClick={selectAll} onChange={e => setForm(f => ({ ...f, minRequests: e.target.value }))} /></label>
            </div>
            <label style={{ marginTop: 8, display: "flex", gap: 8, alignItems: "center", cursor: "pointer" }}>
              <input type="checkbox" checked={form.isDefault} onChange={e => setForm(f => ({ ...f, isDefault: e.target.checked }))} />
              Set as default profile
            </label>
            <div style={{ display: "flex", gap: 10, marginTop: 14 }}>
              <Button className="amber-button" disabled={busy} onClick={save}>{busy ? "Saving…" : editId ? "Save changes" : "Create"}</Button>
              <Button className="ghost-button" onClick={() => setShowForm(false)}>Cancel</Button>
            </div>
          </section>
        )}

        {profiles.length === 0 ? (
          <section className="panel">
            <div className="no-data">No SLO profiles yet<span>Create a profile to start grading your runs.</span></div>
          </section>
        ) : profiles.map(p => (
          <section key={p.id} className="panel" style={{ marginBottom: "1rem" }}>
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "flex-start", padding: "14px 16px 10px" }}>
              <div>
                <strong style={{ fontSize: 15 }}>{p.name}</strong>
                {p.isDefault && <span style={{ marginLeft: 8, display: "inline-block" }}><Status tone="blue">DEFAULT</Status></span>}
                <div style={{ color: "#78818b", fontSize: 12, marginTop: 4, fontFamily: "monospace" }}>
                  {p.p95Ms != null && <span>p95 ≤ {p.p95Ms}ms</span>}
                  {p.p99Ms != null && <span style={{ marginLeft: 8 }}>p99 ≤ {p.p99Ms}ms</span>}
                  {p.maxErrorRate != null && <span style={{ marginLeft: 8 }}>errors ≤ {(p.maxErrorRate * 100).toFixed(1)}%</span>}
                  {p.minThroughput != null && <span style={{ marginLeft: 8 }}>throughput ≥ {p.minThroughput} req/s</span>}
                  <span style={{ marginLeft: 8 }}>min {p.minRequests} req</span>
                </div>
              </div>
              <div style={{ display: "flex", gap: 8 }}>
                {!p.isDefault && <button className="text-link" title="Set as default" onClick={() => setDefault(p.id)}><Star size={13} /></button>}
                <button className="text-link" title="Edit" onClick={() => openEdit(p)}><Edit2 size={13} /></button>
                <button className="text-link" title="Delete" style={{ color: "#e05252" }} disabled={deleting === p.id} onClick={() => del(p.id, p.name)}><Trash2 size={13} /></button>
              </div>
            </div>
            {previews[p.id] && previews[p.id].length > 0 && (
              <div style={{ padding: "0 16px 12px", borderTop: "1px solid #1d2228", marginTop: 4 }}>
                <p className="eyebrow" style={{ margin: "10px 0 6px", fontSize: 10 }}>LAST RUNS PREVIEW</p>
                {previews[p.id].map(row => (
                  <div key={row.runId} style={{ display: "flex", gap: 10, alignItems: "center", fontSize: 12, marginBottom: 4 }}>
                    <VerdictBadge v={row.verdict} />
                    <span style={{ color: "#a8b0b8" }}>{row.name}</span>
                    {row.reason && <span style={{ color: "#78818b", fontSize: 11 }}>{row.reason}</span>}
                  </div>
                ))}
              </div>
            )}
          </section>
        ))}
      </div>
    </Layout>
  );
}
