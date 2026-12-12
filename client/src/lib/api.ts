import type { Run, Analysis, PreviewPoint } from "@/types";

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
  getRuns(): Promise<Run[]> {
    return request("/runs");
  },
  getRun(id: string): Promise<Run> {
    return request(`/runs/${id}`);
  },
  createRun(payload: {
    name: string;
    url: string;
    method: string;
    users: number;
    durationSeconds: number;
    pattern: string;
    thinkTimeMs: number;
    headers: Record<string, string>;
    body: string;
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
  getAnalysis(id: string): Promise<Analysis> {
    return request(`/runs/${id}/analysis`);
  },
  getPatternPreview(pattern: string, users: number, duration: number): Promise<PreviewPoint[]> {
    return request(`/patterns/preview?pattern=${encodeURIComponent(pattern)}&users=${users}&duration=${duration}`);
  },
  eventsUrl(id: string): string {
    return `${BASE}/runs/${id}/events`;
  },
};

export function fmt(v: number | null | undefined, suffix = ""): string {
  if (v === null || v === undefined) return "No data available";
  return `${typeof v === "number" && !Number.isInteger(v) ? v.toFixed(2) : v}${suffix}`;
}
