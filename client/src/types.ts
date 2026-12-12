export type RunStatus = "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED";

export type Metrics = {
  requestCount: number;
  successCount: number;
  errorCount: number;
  avgLatencyMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
  throughput: number | null;
  errorRate: number | null;
};

export type Run = {
  id: string;
  request: {
    name: string;
    url: string;
    method: string;
    users: number;
    durationSeconds: number;
    pattern: string;
  };
  status: RunStatus;
  metrics: Metrics;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  failureReason: string | null;
};

export type Analysis = {
  diagnosis: string;
  evidence: string[];
};

export const EMPTY_METRICS: Metrics = {
  requestCount: 0,
  successCount: 0,
  errorCount: 0,
  avgLatencyMs: null,
  p50Ms: null,
  p95Ms: null,
  p99Ms: null,
  throughput: null,
  errorRate: null,
};
