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

export type SloRules = {
  p95Ms: number | null;
  p99Ms: number | null;
  maxErrorRate: number | null;
  minThroughput: number | null;
  minRequests: number;
};

export type SloProfile = {
  id: string;
  name: string;
  isDefault: boolean;
  p95Ms: number | null;
  p99Ms: number | null;
  maxErrorRate: number | null;
  minThroughput: number | null;
  minRequests: number;
  createdAt: string;
  updatedAt: string;
};

export type RuleResult = {
  rule: string;
  limit: number;
  measured: number | null;
  unit: string;
  result: "PASS" | "FAIL" | "NO_DATA";
  marginPct: number | null;
};

export type TimelineResult = {
  gradedSeconds: number;
  breachingSeconds: number;
  breachingPct: number;
  firstBreachSecond: number | null;
  longestStreakSeconds: number;
  noDataSeconds: number;
  note: string;
};

export type VerdictResponse = {
  runId: string;
  verdict: "PASS" | "FAIL" | "NO_DATA" | null;
  finalVerdict: boolean;
  partial: boolean;
  computedOnRead: boolean;
  adHoc: boolean;
  reason: string | null;
  requests: number;
  minRequests: number;
  profileName: string | null;
  rules: RuleResult[];
  timeline: TimelineResult | null;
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
  slo: SloRules | null;
  sloProfileName: string | null;
  verdict: "PASS" | "FAIL" | "NO_DATA" | null;
  isBaseline: boolean;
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

export type Evidence = {
  label: string;
  value: string;
  unit: string;
};

export type Finding = {
  id: string;
  severity: "INFO" | "WARNING" | "CRITICAL";
  title: string;
  statement: string;
  evidence: Evidence[];
};

export type ReportModel = {
  schemaVersion: string;
  ruleSetVersion: string;
  generatedAt: string;
  runId: string;
  runName: string;
  status: RunStatus;
  verdict: "PASS" | "FAIL" | "NO_DATA" | null;
  partial: boolean;
  samplesComplete: boolean;
  testConfig: {
    target: string;
    method: string;
    pattern: string;
    users: string;
    durationSeconds: number | null;
    thinkTimeMs: number;
    headerNames: string[];
  };
  keyNumbers: {
    requests: number;
    successRate: number | null;
    p50Ms: number | null;
    p95Ms: number | null;
    p99Ms: number | null;
    throughput: number | null;
    errorCount: number;
    actualDurationSeconds: number | null;
  };
  findings: Finding[];
  sloRules: RuleResult[] | null;
  errorBreakdown: {
    total: number;
    errors4xx: number;
    errors5xx: number;
    errorsNetwork: number;
    firstErrorAtSecond: number | null;
    usersAtFirstError: number | null;
  };
  stepReport: {
    outcome: string;
    safeUsers: number | null;
    breakUsers: number | null;
    steps: Array<{
      stepIndex: number;
      users: number;
      verdict: "PASS" | "FAIL" | "NO_DATA";
      requests: number;
      p95Ms: number | null;
      errorRate: number | null;
      machineReason: string | null;
      humanReason: string | null;
    }>;
  } | null;
  limits: Array<{ id: string; text: string }>;
};

export type PreviewPoint = {
  second: number;
  activeUsers: number;
};

export type SeriesPoint = { second: number; p95Ms: number | null };

export type CompareThresholds = {
  latencyPctThreshold: number;
  latencyAbsMsThreshold: number;
  errorRatePpThreshold: number;
  minRequestsPerRun: number;
  includeThroughput: boolean;
};

export type MetricResult = {
  name: string;
  baseline: number | null;
  current: number | null;
  absoluteChange: number | null;
  percentChange: number | null;
  direction: "WORSE" | "BETTER" | "SAME";
  beyondThreshold: boolean;
  countsTowardRegression: boolean;
  support: {
    method: string;
    value: number | null;
    n: number;
    level: "HIGH" | "MEDIUM" | "LOW";
  } | null;
};

export type SloChange = {
  baseline: string | null;
  current: string | null;
  callout: string | null;
};

export type CapacityResult = {
  status: "REGRESSION" | "IMPROVEMENT" | "NO_CHANGE" | "INCONCLUSIVE";
  baselineSafe: number | null;
  currentSafe: number | null;
  baselineBreak: number | null;
  currentBreak: number | null;
  baselinePeakThroughput: number | null;
  currentPeakThroughput: number | null;
  resolution: string;
};

export type CompareResult = {
  comparable: boolean;
  blockers: string[];
  warnings: string[];
  status: "REGRESSION" | "IMPROVEMENT" | "NO_CHANGE" | "INCONCLUSIVE";
  confidence: "HIGH" | "MEDIUM" | "LOW" | null;
  summary: string;
  metrics: MetricResult[];
  sloChange: SloChange | null;
  capacity: CapacityResult | null;
  series: { baseline: SeriesPoint[]; current: SeriesPoint[] };
  thresholds: CompareThresholds;
  ruleSetVersion: string;
  generatedAt: string;
};

export const EMPTY_METRICS: Metrics = {
  requestCount: 0, successCount: 0, errorCount: 0,
  avgLatencyMs: null, p50Ms: null, p95Ms: null, p99Ms: null,
  throughput: null, errorRate: null,
};
