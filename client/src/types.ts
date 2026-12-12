export type RunStatus = "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED" | "CANCELLED";
export type PatternKey = "BASELINE" | "RAMP_UP" | "SPIKE";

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

export type StepPlan = {
  startUsers: number;
  stepUsers: number;
  stepDurationSec: number;
  warmupSec: number;
  maxUsers: number;
  sloP95Ms: number;
  sloMaxErrorRate: number;
  minRequestsPerStep: number;
  confirmSteps: number;
  thinkTimeMs: number;
};

export type StepVerdict = "PASS" | "FAIL" | "NO_DATA";

export type RunStepResult = {
  stepIndex: number;
  users: number;
  verdict: StepVerdict;
  machineReason: string | null;
  humanReason: string | null;
  requests: number;
  p95Ms: number | null;
  errorRate: number | null;
  measuredAt: string;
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
    thinkTimeMs: number;
    stepPlan: StepPlan | null;
  };
  status: RunStatus;
  metrics: Metrics;
  resolvedUrl: string | null;
  samplesComplete: boolean;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  failureReason: string | null;
};

export type SampleCumulative = {
  totalRequests: number;
  totalErrors: number;
  errorRate: number;
  p50: number | null;
  p95: number | null;
  p99: number | null;
  avg: number | null;
};

export type Sample = {
  second: number;
  activeUsers: number;
  requests: number;
  errors: number;
  errors4xx: number;
  errors5xx: number;
  errorsNetwork: number;
  throughput: number;
  p50: number | null;
  p95: number | null;
  p99: number | null;
  avg: number | null;
  max: number | null;
  cumulative: SampleCumulative | null;
};

export type Analysis = {
  diagnosis: string;
  evidence: string[];
};

export type PreviewPoint = {
  second: number;
  activeUsers: number;
};

export const EMPTY_METRICS: Metrics = {
  requestCount: 0, successCount: 0, errorCount: 0,
  avgLatencyMs: null, p50Ms: null, p95Ms: null, p99Ms: null,
  throughput: null, errorRate: null,
};
