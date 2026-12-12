import type { Run, Analysis, PreviewPoint, Sample, StepPlan, RunStepResult, SloProfile, SloRules, VerdictResponse, ReportModel, CompareResult, CompareThresholds } from "@/types";

const BASE = import.meta.env.VITE_API_BASE_URL || "http://localhost:8080/api";

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(`${BASE}${path}`, init);
  if (!res.ok) {
    let message = res.statusText;
    try {
      const body = await res.json();
      if (body?.message) message = body.message;
      else if (body?.error) message = body.error;
    } catch {}
    throw new ApiError(message, res.status);
  }
  if (res.status === 204) return undefined as unknown as T;
  return res.json();
}

export class ApiError extends Error {
  constructor(message: string, public readonly status: number) {
    super(message);
    this.name = "ApiError";
  }
}

export const api = {
  health(): Promise<{ status: string }> {
    return request("/health");
  },
  getRuns(limit = 50, offset = 0): Promise<Run[]> {
    return request(`/runs?limit=${limit}&offset=${offset}`);
  },
  getRun(id: string): Promise<Run> {
    return request(`/runs/${id}`);
  },
  createRun(payload: {
    name: string; url: string; method: string; users: number;
    durationSeconds: number; pattern: string; thinkTimeMs: number;
    headers: Record<string, string>; body: string;
    stepPlan?: StepPlan;
    skipTlsVerification?: boolean;
    sloProfileId?: string;
    sloP95Ms?: number; sloP99Ms?: number; sloMaxErrorRate?: number;
    sloMinThroughput?: number; sloMinRequests?: number;
  }): Promise<Run> {
    return request("/runs", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });
  },
  startRun(id: string): Promise<{ status: string }> {
    return request(`/runs/${id}/start?confirm=true`, { method: "POST" });
  },
  stopRun(id: string): Promise<{ status: string }> {
    return request(`/runs/${id}/stop`, { method: "POST" });
  },
  deleteRun(id: string): Promise<void> {
    return request(`/runs/${id}`, { method: "DELETE" });
  },
  getAnalysis(id: string): Promise<Analysis> {
    return request(`/runs/${id}/analysis`);
  },
  getSamples(id: string): Promise<{ samples: Sample[]; complete: boolean }> {
    return request(`/runs/${id}/samples`);
  },
  getSteps(id: string): Promise<{ plan: StepPlan | null; steps: RunStepResult[]; outcome?: string; safeUsers?: number | null; breakUsers?: number | null }> {
    return request(`/runs/${id}/steps`);
  },
  samplesUrl(id: string): string {
    return `${BASE}/runs/${id}/samples.csv`;
  },
  eventsUrl(id: string): string {
    return `${BASE}/runs/${id}/events`;
  },
  getPatternPreview(pattern: string, users: number, duration: number): Promise<PreviewPoint[]> {
    return request(`/patterns/preview?pattern=${encodeURIComponent(pattern)}&users=${users}&duration=${duration}`);
  },
  // SLO profiles
  getSloProfiles(): Promise<SloProfile[]> {
    return request("/slo-profiles");
  },
  createSloProfile(data: {
    name: string; p95Ms?: number; p99Ms?: number; maxErrorRate?: number;
    minThroughput?: number; minRequests?: number; isDefault?: boolean;
  }): Promise<SloProfile> {
    return request("/slo-profiles", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(data) });
  },
  updateSloProfile(id: string, data: {
    name: string; p95Ms?: number; p99Ms?: number; maxErrorRate?: number;
    minThroughput?: number; minRequests?: number;
  }): Promise<SloProfile> {
    return request(`/slo-profiles/${id}`, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(data) });
  },
  deleteSloProfile(id: string): Promise<void> {
    return request(`/slo-profiles/${id}`, { method: "DELETE" });
  },
  setSloProfileDefault(id: string): Promise<void> {
    return request(`/slo-profiles/${id}/default`, { method: "POST" });
  },
  previewSloProfile(id: string): Promise<{ runId: string; name: string; verdict: string | null; reason: string | null }[]> {
    return request(`/slo-profiles/${id}/preview`);
  },
  // Verdict
  getVerdict(id: string): Promise<VerdictResponse> {
    return request(`/runs/${id}/verdict`);
  },
  whatIfVerdict(id: string, slo: Partial<SloRules> & { minRequests?: number }): Promise<VerdictResponse> {
    return request(`/runs/${id}/verdict/what-if`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(slo) });
  },
  // Report
  getReport(id: string): Promise<ReportModel> {
    return request(`/runs/${id}/report`);
  },
  reportHtmlUrl(id: string): string {
    return `${BASE}/runs/${id}/report.html`;
  },
  reportHtmlDownloadUrl(id: string): string {
    return `${BASE}/runs/${id}/report.html?download=true`;
  },
  reportMdUrl(id: string): string {
    return `${BASE}/runs/${id}/report.md`;
  },
  // Comparison
  compare(baselineId: string, currentId: string, params?: Partial<CompareThresholds>): Promise<CompareResult> {
    return request(`/compare?baseline=${encodeURIComponent(baselineId)}&current=${encodeURIComponent(currentId)}${buildThresholdParams(params)}`);
  },
  compareWithBaseline(currentId: string, params?: Partial<CompareThresholds>): Promise<CompareResult> {
    return request(`/compare/baseline?current=${encodeURIComponent(currentId)}${buildThresholdParams(params)}`);
  },
  setBaseline(id: string): Promise<void> {
    return request(`/runs/${id}/baseline`, { method: "PUT" });
  },
  clearBaseline(id: string): Promise<void> {
    return request(`/runs/${id}/baseline`, { method: "DELETE" });
  },
  getHistory(id: string): Promise<Run[]> {
    return request(`/runs/${id}/history`);
  },
};

function buildThresholdParams(params?: Partial<CompareThresholds>): string {
  if (!params) return "";
  const parts: string[] = [];
  if (params.latencyPctThreshold != null) parts.push(`latencyPct=${params.latencyPctThreshold}`);
  if (params.latencyAbsMsThreshold != null) parts.push(`latencyAbs=${params.latencyAbsMsThreshold}`);
  if (params.errorRatePpThreshold != null) parts.push(`errorRatePp=${params.errorRatePpThreshold}`);
  if (params.minRequestsPerRun != null) parts.push(`minRequests=${params.minRequestsPerRun}`);
  if (params.includeThroughput != null) parts.push(`includeThroughput=${params.includeThroughput}`);
  return parts.length ? "&" + parts.join("&") : "";
}

export function fmt(v: number | null | undefined, suffix = ""): string {
  if (v === null || v === undefined) return "No data available";
  return `${typeof v === "number" && !Number.isInteger(v) ? v.toFixed(2) : v}${suffix}`;
}
