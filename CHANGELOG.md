# Changelog

---

## Feature 6 — Real SLOs (promise → honest verdict)

Every finished fixed-load run can now be graded against named, reusable SLO thresholds. Runs get one honest PASS / FAIL / NO_DATA verdict. Breaking-point runs keep their own per-step verdicts and do not receive a run-level verdict.

### Database

**V6 migration** (`V6__slo_profiles.sql`):
- `slo_profiles` table: `id`, `name` (unique case-insensitive), `p95_ms`, `p99_ms`, `max_error_rate`, `min_throughput`, `min_requests`, `is_default`, `created_at`, `updated_at`.
- `runs.slo_json TEXT` — SloRules snapshot (never changes after creation).
- `runs.slo_profile_name VARCHAR(60)` — name of profile at time of run.
- `runs.verdict VARCHAR(16)` — fast column for list queries ("PASS"/"FAIL"/"NO_DATA"/NULL).
- `runs.verdict_json TEXT` — full RunVerdict (rules, reason, flags) without timeline.

### Backend — new models

- **`SloRules`** (record) — 5 fields: `p95Ms`, `p99Ms`, `maxErrorRate`, `minThroughput`, `minRequests`. `SloRules.of()` validates: at least one rule, p99≥p95 if both set, ranges, 10≤minRequests≤10000.
- **`RuleResult`** (record) — per-rule row: `rule`, `limit`, `measured`, `unit`, `result` (PASS/FAIL/NO_DATA), `marginPct` (positive=beyond limit, negative=headroom).
- **`RunVerdict`** (record) — `verdict`, `finalVerdict`, `partial`, `computedOnRead`, `adHoc`, `reason`, `requests`, `minRequests`, `profileName`, `rules`.
- **`SloProfile`** (class) — profile entity with `isDefault` serialized via `@JsonProperty`.
- **`TimelineResult`** (record inside `VerdictTimeline`) — per-second breach data.

### Backend — new services/workers

- **`RunVerdictEvaluator`** (pure static) — evaluates SloRules + Metrics + RunStatus → RunVerdict. Order: no SLO → null; insufficient requests → NO_DATA; FAILED/CANCELLED → FAIL+partial if breaches, else NO_DATA "did not complete"; any rule fails → FAIL; PASS. RUNNING returns `finalVerdict=false`.
- **`VerdictTimeline`** (pure static) — grades each `run_samples` row; returns breach count, first breach, longest streak.
- **`RunSampler`** — histogram now records latency in microseconds (÷1000 on read) for fractional-ms p95/p99 on cumulative metrics.

### Backend — repositories and controllers

- **`SloProfileRepository`** — CRUD, `setDefault` (`@Transactional`), `nameExistsExcluding` (case-insensitive), `findLastCompletedNonStep`.
- **`SloProfileController`** (`/api/slo-profiles`) — CRUD + `/default` + `/preview` (last 5 completed fixed runs graded ad-hoc).
- **`RunController`** — added `GET /api/runs/{id}/verdict` and `POST /api/runs/{id}/verdict/what-if`.
- **`RunService`** — attaches SLO snapshot at `createRun` time; persists verdict in the same `runs.update` call as status at run completion (COMPLETED/FAILED/CANCELLED); `computedOnRead` for crash/legacy; `getAnalysis` now cites SLO rules when present; `getVerdict`, `whatIfVerdict` methods.

### Backend — tests

- **`RunVerdictEvaluatorTest`** (22 tests) — exact limits, margins, NO_DATA, FAILED/CANCELLED, RUNNING, SloRules validation.
- **`SloProfileApiTest`** (6 tests) — CRUD, duplicate name, setDefault, deleteDefault, SLO on step run rejected.
- **`RunVerdictApiTest`** (8 tests) — no-SLO run, custom SLO stored, NO_DATA for unstarted, what-if adHoc, what-if validation, what-if on step run rejected, verdict in list.

**Total: 104 tests, 0 failures.**

### Frontend

- **`/slos` page** — list, create, edit, delete, set-default, preview (last 5 runs). Error rate shown/stored as %.
- **Configure page** — SLO section in load-test mode: "No SLO" / "Use profile" / "Custom" toggle.
- **RunDetail page** — PASS/FAIL/NO_DATA verdict banner with rule table (rule, limit, measured, margin, result); "What if…" ad-hoc re-grader.
- **Runs page** — verdict badge alongside status.
- **types.ts** — `SloRules`, `SloProfile`, `RuleResult`, `TimelineResult`, `VerdictResponse`; `Run` type updated.

### Known limitations (not bugs)

- Acceptance tests (spec §6) require the Docker stack to be running and were not automated in CI.
- Timeline granularity is per saved sample row (1 s), not per individual request.
- The 50-profile limit and duplicate-name check are application-layer only (no DB UNIQUE constraint in H2 migration).

---

## Feature 5 — Breaking-point finder

Finds the VU count at which your API starts violating its SLO by running a staircase: step up users, measure each step, and stop when the SLO is broken `confirmSteps` times in a row.

### Database

**V5 migration** (`V5__run_steps.sql`):
- `step_plan_json TEXT` column added to `runs` (NULL for plain load tests)
- `run_steps` table: `(run_id, step_index)` PK; columns `users`, `verdict` (PASS/FAIL/NO_DATA), `machine_reason`, `human_reason`, `requests`, `p95_ms`, `error_rate`, `measured_at`; `ON DELETE CASCADE`

---

### Backend

**`StepPlan`** — validated record (10 fields): `startUsers`, `stepUsers`, `stepDurationSec`, `warmupSec`, `maxUsers`, `sloP95Ms`, `sloMaxErrorRate`, `minRequestsPerStep`, `confirmSteps`, `thinkTimeMs`. Factory `StepPlan.of(…, maxDurationSeconds)` throws `ResponseStatusException(400)` with the offending field name. Derived: `stepCount()`, `usersAtStep(i)`, `measureSec()`.

**`StepVerdict`** — record: `verdict` (PASS/FAIL/NO_DATA), `machineReason` (null for non-FAIL), `humanReason` (null for non-FAIL).

**`SloEvaluator`** — pure static class. Equal-to-threshold = PASS; strictly greater = FAIL. Returns NO_DATA when requests < minRequests or latency/errorRate is null.

**`RunStep`** — record mirroring `run_steps` table row.

**`RunStepRepository`** — `insert`, `findByRunId`, `deleteByRunId` (plain INSERT, H2-safe).

**`RunSampler`** — added `RunSampler(IntSupplier activeUsersSupplier)` constructor for stepped mode; caller (step runner) owns an `AtomicInteger` and passes `::get`, updated at each step boundary.

**`DemoService`** — added `/api/capacity` endpoint: `DEMO_CAPACITY` (default 20), `DEMO_SERVICE_MS` (default 50), `DEMO_QUEUE` (default 40). Fair `Semaphore` limits concurrency; excess requests beyond capacity+queue shed immediately with 503. `docker-compose.yml` updated with the three env vars.

**`StepRunner`** — Spring component; for each step: warmup phase (observations to global sampler only) then measurement phase (observations to both global sampler and per-step queue). After measuring: `SloEvaluator.evaluate()` → `RunStepRepository.insert()` → `RunEventBus.publishStep()`. Breaks on `confirmSteps` consecutive FAILs; PASS or NO_DATA resets the streak.

**`LoadWorker`** — added `executeFixed(run, users, durationSec, onObs, cancelFlag)` for flat-VU fixed-duration execution used by StepRunner.

**`RunEventBus`** — added `publishStep(runId, RunStep)` broadcasting a `"step"` SSE event.

**`RunRequest`** — added `stepPlan: StepPlan` field (null = plain load test).

**`RunRepository`** — reads/writes `step_plan_json` via `ObjectMapper`.

**`RunService`** — injected `StepRunner` + `RunStepRepository`; `startRun()` routes by `stepPlan != null`; `executeStepRun()` mirrors `execute()` using `RunSampler(currentVus::get)`; `validateStepRequest()` for step runs (skips pattern/users/duration checks, backfills display fields from the plan); `getSteps(id)` → `{plan, steps[]}`, `toStepMap()`.

**`RunController`** — injected `RunStepRepository`; `GET /api/runs/{id}/steps` returns `{plan, steps[]}`; `replayFromDb()` now also replays `"step"` SSE events after samples.

---

### Tests

| Class | Tests | What is covered |
|---|---|---|
| `SloEvaluatorTest` | 12 | PASS/FAIL/NO_DATA, threshold boundaries, equal-to = PASS |
| `StepPlanTest` | 26 | Every field limit, 600s worst-case cap, `stepCount()`, `usersAtStep()`, `measureSec()` |
| `StepRunnerTest` | 6 | All-pass, break after N consecutive fails, reset on PASS, NO_DATA no-break, NO_DATA resets streak, cancel-flag abort |
| `StepsApiTest` | 4 | 404 for unknown run, empty steps for plain run, plan persisted for step run, invalid plan → 400 |

---

### Frontend

**`types.ts`** — added `StepPlan`, `StepVerdict`, `RunStepResult`; `Run.request` gains `stepPlan: StepPlan | null`.

**`lib/api.ts`** — added `getSteps(id)`; `createRun` payload accepts optional `stepPlan`.

**`useEventSource`** — added `steps: RunStepResult[]` state; `"step"` SSE events upsert by `stepIndex`.

**`Configure`**:
- Mode toggle: "Load test" / "Breaking-point finder" (reuses `.pattern-tabs` CSS)
- Step plan form: staircase (startUsers/stepUsers/maxUsers), timing (stepDurationSec/warmupSec), SLO thresholds (p95 budget, max error rate %), sampling (minRequestsPerStep/confirmSteps/thinkTimeMs)
- Computed summary: step count, total duration, amber warning when > 600s or measureSec < 2
- `/api/capacity` added to DEMO_PRESETS
- `startStep()` POSTs with `stepPlan` field; navigates to new run

**`RunDetail`**:
- Step lede: "N steps · X→Y VUs · breaking-point finder"
- Result banner (finished step runs): red "Breaking point: N VUs" or green "No breaking point found"
- Staircase BarChart: one bar per expected step, coloured by verdict (PASS=#4ade80, FAIL=#e05252, NO_DATA=#F2B84B, PENDING=#343b43)
- Step table: Step #, VUs, Verdict, Requests, p95 (ms), Error rate
- Historic step fetch: `api.getSteps(id)` for finished step runs

**`Runs`** — Pattern column shows "step" for step runs.

---

## Feature 4 — Saved samples (flight recorder)

### Database

**V4 migration** (`V4__run_samples.sql`):
- `run_samples` table: `(run_id, elapsed_sec)` primary key prevents duplicates; `ON DELETE CASCADE` removes samples with the run; works on both H2 and PostgreSQL
- Columns: `active_users`, `requests`, `errors`, `errors_4xx`, `errors_5xx`, `errors_network` (error breakdown for feature 7), `avg_ms/p50_ms/p95_ms/p99_ms/max_ms` (nullable — never fake zero)
- `samples_complete BOOLEAN NOT NULL DEFAULT false` added to `runs`; becomes `true` only after a successful `SampleWriter.flush()`, never before

**`docker-compose.yml`** — switched from `timescale/timescaledb:2.17.2-pg16` to `postgres:16` (nothing in the codebase uses TimescaleDB features; README claim removed)

---

### Backend

**`RunSample`** — new record matching `run_samples` columns

**`RunSampleRepository`** — JDBC repository: `insertBatch` (batch insert with `ON CONFLICT DO NOTHING`), `findByRunId`, `deleteByRunId`

**`SampleWriter`** — per-run async batch writer:
- `LinkedBlockingQueue<RunSample>` (capacity 1200) — absorbs DB slowness without blocking the test
- Dedicated virtual thread drains and batch-inserts every 2 seconds
- Queue overflow → `hadFailure()` → `samplesComplete=false`
- `flush()` stops the loop, waits for thread to drain, does a final drain

**`Sample`** — added `errors4xx`, `errors5xx`, `errorsNetwork`, `max` fields

**`RunSampler`** — `tick()` now computes error breakdown and max latency per second

**`RunEventBus`** — added `hasBuffer(runId)` for DB-replay fallback

**`Run`** — added `samplesComplete` field

**`RunRepository`** — `update()` and `insert()` include `samples_complete`; added `findAllPaged(limit, offset)`, `deleteById()` (cascade deletes samples)

**`RunService`** — integrated `SampleWriter`:
- `execute()`: creates `SampleWriter` per run; calls `writer.flush()` before `setStatus(COMPLETED)` — the final flush rule
- `samplesComplete` = `!writer.hadFailure()`; set for COMPLETED, FAILED, and CANCELLED paths
- Added `deleteRun(id)` (409 if RUNNING), `getSamples(id)` (returns `{samples, complete}`), `getSamplesCsv(id)`
- `getAllRuns` now accepts `limit`/`offset`
- `toSampleMap(RunSample)` converts DB rows to the same JSON shape as SSE `sample` events

**`RunController`** — new endpoints:
- `GET /api/runs?limit=&offset=` (default 50, max 200)
- `GET /api/runs/{id}/samples` → `{samples, complete}`
- `GET /api/runs/{id}/samples.csv` → download
- `DELETE /api/runs/{id}` → 204 (cascade); 409 if RUNNING
- `GET /api/runs/{id}/events` — if run is finished and no memory buffer, `replayFromDb()` replays all saved samples from DB as SSE events, then sends `done`

---

### Frontend

**`types.ts`** — `Run` gets `samplesComplete`; `Sample` gets `errors4xx/5xx/network`, `max`, nullable `cumulative`

**`lib/api.ts`** — `getRuns(limit, offset)`, `getSamples(id)`, `deleteRun(id)`, `samplesUrl(id)` (CSV download link)

**`RunDetail`** — LIVE/RECORDED modes:
- RUNNING: SSE stream (existing)
- Finished: loads from `GET /runs/{id}/samples`; badge shows "RECORDED"
- `samplesComplete=false` shows "Chart data incomplete" warning
- Stat cards: cumulative from last live sample when RUNNING; `run.metrics` when finished
- Download CSV button when finished

**`Overview`** — real per-second line chart from `GET /runs/{latest_id}/samples` instead of a single dot

**`Runs`** — clickable rows navigate to `/runs/:id`; delete button with `window.confirm`; CSV download link; "incomplete data" note when `samplesComplete=false`

---

## Feature 3 — Live SSE streaming

### Backend

**`Observation`** — added `completedAtMs` (ms since worker started); all tests updated

**`RunStatus`** — added `CANCELLED`

**`Sample`** record — one per second: `second`, `activeUsers`, `requests`, `errors`, `throughput`, per-second `p50/p95/p99/avg` (null when no requests — never a fake zero), and a `Cumulative` nested record for running totals

**`SampleBuffer`** — in-memory replay buffer, max 600 samples; supports `since(fromEventId)` for reconnect

**`RunSampler`** — per-run aggregator:
- Worker virtual threads call `accept(Observation)` lock-free via `ConcurrentLinkedQueue`
- Scheduled ticker calls `tick()` every second: drains the queue, computes per-second exact percentiles (small window), accumulates into `HdrHistogram` (fixed memory, no re-sorting)
- `getCumulativeMetrics()` reads from the histogram — accurate percentiles, O(1) memory regardless of run length

**`RunEventBus`** (`@Component`) — manages SSE subscribers per run:
- `initRun` / `cleanupRun` (10-minute deferred buffer cleanup)
- `subscribe(runId, currentStatus, fromEventId)` — synchronized replay + live-listener add, no gap between them
- `publishSample` / `publishStatus` / `publishDone` — dead clients are removed automatically
- Keepalive comment every 15s to prevent proxy disconnects
- Max 20 viewers per run

**`LoadWorker`** — refactored:
- Signature: `execute(Run, Consumer<Observation>, AtomicBoolean cancelFlag)`
- Each VU calls `onObservation.accept(obs)` per response — no accumulation in memory, no O(n) copy
- `cancelFlag` checked in main loop and in each VU thread → enables `stopRun`
- `completedAtMs` recorded in every `Observation`

**`RunService`** — integrated:
- `ScheduledExecutorService samplerPool` ticks the sampler every second; flushes to DB every 5 ticks
- `cancelFlags` map → `stopRun(id)` sets the flag; worker exits cleanly
- Publishes `status` + `done` SSE events on completion/failure/cancellation
- Final metrics written from `RunSampler.getCumulativeMetrics()`

**`RunController`**:
- `GET /api/runs/{id}/events` — SSE endpoint; sets `Cache-Control: no-cache` and `X-Accel-Buffering: no`; reads `Last-Event-ID` header for reconnect
- `POST /api/runs/{id}/stop` — signals cancellation

**`pom.xml`** — added `org.hdrhistogram:HdrHistogram:2.2.2`; restored `spring-boot-starter-webflux` as `test` scope (provides `WebTestClient` for SSE integration tests)

---

### Frontend

**`useEventSource` hook** — wraps native `EventSource`; tracks `Last-Event-ID` for reconnect; handles `sample`, `status`, `done`, `keepalive` events; caps browser-side sample buffer at 600; exposes `connectionState` (connecting / live / reconnecting / ended)

**`RunDetail` page** (`/runs/:id`) — new live page:
- Connection badge: LIVE (pulsing), RECONNECTING, ENDED
- Progress bar: elapsed vs duration
- 4 stat cards updating live from `sample.cumulative`
- Main `ComposedChart`: p95 latency (line, left axis) + requests per second (bar, right axis); animation off; tooltip shows request count so a p99 from 3 requests isn't over-trusted
- Active users `AreaChart` (step shape, matches crowd-shape preview from Configure)
- Errors-per-second `BarChart`
- Stop button (visible only while RUNNING)
- Links to run history and full report

**`Configure`** — after a successful start, navigates to `/runs/:id` instead of `/`

**`App.tsx`** — added `/runs/:id` route

**`useRuns`** — polling interval reduced from 2s to 10s (live data comes via SSE, not polling)

---

### Tests

- `MetricAggregationTest` — updated `Observation` constructor calls for new `completedAtMs` field
- `RealLoadWorkerTest` — updated for new `execute(run, callback, cancelFlag)` signature; asserts `completedAtMs >= 0`

---

## Feature 2 — Full test form, real patterns, safe targets

### Backend

**Pattern enum (2.2)**
- Added `Pattern` enum (`BASELINE`, `RAMP_UP`, `SPIKE`) — unknown values now return 400 instead of silently running as baseline; `"rampup"` (no separator) is explicitly rejected
- `Pattern.fromValue()` is case-insensitive and accepts hyphens (`ramp-up` → `RAMP_UP`)

**PatternScheduler (2.2)**
- New `PatternScheduler` utility with two pure functions shared by both the worker and the preview endpoint, so the chart can't lie
  - `schedule(pattern, index, users, durationSeconds)` → `VuSchedule(startMs, stopMs)` per VU
  - `preview(pattern, users, durationSeconds)` → `[{second, activeUsers}]` list
- Baseline: all VUs start at 0, run full duration
- Ramp-up: VUs join evenly across first half; all stay until the end
- Spike: 10% steady crowd (min 1) runs full duration; remaining VUs only active from 40%–70%

**LoadWorker (2.2)**
- Replaced `rampDelayMs` with `PatternScheduler.schedule()` — each VU has its own `startMs` and `stopMs`
- Added think-time support: VU sleeps `thinkTimeMs` between requests

**TargetRewriter fix (2.3)**
- Fixed silent wrong-server bug: only `localhost:8081` is rewritten to `demo-service:8081`
- Any other loopback port inside Docker throws: `"Inside Docker, localhost refers to the API container. Use host.docker.internal:PORT."`

**HeaderMasker (2.4)**
- New `HeaderMasker` — blocks forbidden headers, detects sensitive headers, masks values as `••••••`
- `getAllRuns()`, `createRun()`, `getRun()` all mask headers before returning JSON

**Validation additions**
- Forbidden headers, unknown pattern, `RAMP_UP`/`SPIKE` with <2 users, think time >5000ms all return 400

**New DB columns (V3)**
- `think_time_ms INT NOT NULL DEFAULT 0`
- `resolved_url TEXT` — address the worker actually called

**New endpoint**
- `GET /api/patterns/preview?pattern=&users=&duration=` — returns `[{second, activeUsers}]`

---

### Frontend

**Configure page — full rebuild (2.1)**
- Demo presets dropdown, URL with host hint, method selector, headers add/remove rows, body for POST/PUT/PATCH, users slider, duration, think time slider, pattern cards with crowd-shape preview chart
- Confirm box shows method, URL, VUs, duration, pattern, think time
- Pre-fill from re-run via `sessionStorage`; forbidden headers blocked client-side before submit

**Runs page (2.3)**
- Shows `resolvedUrl` column; Re-run button pre-fills Configure form

**Report page (2.3)**
- Shows "Requested target" and "Resolved target"; shows think time; updated lede explains load generation

---

### Tests

- `RealLoadWorkerTest` — fixed broken `Run` constructor (Feature 1 `RunStatus` enum); added link-local rejection, `localhost:9000` Docker error, outside-Docker pass-through tests
- `PatternSchedulerTest` — new: all three patterns, preview shape, case-insensitive parsing, `"rampup"` rejection

---

## Feature 1 — Honest base, crash recovery, UI cleanup

### Backend

**Crash recovery (1.2)**
- Added `RunStatus` enum (`QUEUED`, `RUNNING`, `COMPLETED`, `FAILED`) — replaces raw strings throughout; typos can no longer invent new states
- Added DB migration `V2__run_lifecycle.sql` — new columns `started_at`, `finished_at`, `failure_reason` on `runs`
- Added `StartupRecovery` `ApplicationRunner` — on every boot, any run still `RUNNING` becomes `FAILED` with reason `"Interrupted: server restarted during run"`
- Worker now saves the real exception message as `failure_reason` instead of only logging it
- `RunRepository.update()` now persists `started_at`, `finished_at`, `failure_reason`

**Safe targets (1.4b)**
- `TargetRewriter` always blocks `169.254.x.x` (link-local / cloud-metadata range)
- By default only `localhost`, `127.0.0.1`, `demo-service`, `host.docker.internal` are allowed; set `pulseforge.allow-any-host=true` to open external targets
- `HttpClient` changed from `NORMAL` to `NEVER` redirect following — a redirect could bounce into a blocked address
- New property `pulseforge.allow-any-host=false` in `application.properties`

**Cleanup**
- Removed `/api/projects` endpoint — was hardcoded fake data
- Removed unused `spring-boot-starter-webflux` from `pom.xml`
- Pinned TimescaleDB Docker image from `latest-pg16` to `2.17.2-pg16`

---

### Frontend

**App structure (1.3)**
- Split monolithic `App.tsx` (35 dense lines) into:
  - `client/src/types.ts` — shared TypeScript types (`Run`, `Metrics`, `RunStatus`, `Analysis`)
  - `client/src/lib/api.ts` — typed fetch wrappers + `ApiError` class + `fmt` helper
  - `client/src/components/Layout.tsx` — sidebar + header
  - `client/src/components/Mark.tsx` — brand SVG
  - `client/src/components/Status.tsx` — status badge
  - `client/src/components/Metric.tsx` — metric card
  - `client/src/hooks/useRuns.ts` — polling hook with `apiDown` flag
  - `client/src/pages/Overview.tsx`
  - `client/src/pages/Configure.tsx`
  - `client/src/pages/Runs.tsx`
  - `client/src/pages/Report.tsx`
  - `client/src/pages/Compare.tsx`
  - `client/src/pages/NotFound.tsx`
- Nav reduced from 11 items to 5: Overview, Configure, Runs, Compare, Report
- Removed screens: Projects & targets, Import OpenAPI, Workload builder, SLO evaluation, Trace correlation, CI enforcement
- Added real 404 page for unknown routes

**Fake elements removed**
- `JD` avatar, `Acme Platform` workspace label, hardcoded `checkout-api` breadcrumb
- Dead Search and Notifications buttons in the topbar
- Workspace switcher dropdown
- Demo service always-on green dot → replaced with live health indicator polling `GET /api/health` every 10s (green = up, red = unreachable, grey = checking)
- "Docs & API guide" button → now a real link to `http://localhost:8080/swagger-ui.html`

**Error handling fix (1.4)**
- Configure form checks `response.ok` before calling `/start` — previously called `/runs/undefined/start` on error
- Shows the server's real error message in a toast on failure
- Shows `"API unreachable"` banner on the Overview page when `GET /api/runs` fails
- Configure form now exposes method, virtual users, and duration fields (were previously hardcoded)

---

### Docs & CI

- `README.md` rewritten — honest status table (Working / Planned), real quick-start, safety section, roadmap
- Added `.github/workflows/ci.yml` — runs `mvn test`, `pnpm check`, and `pnpm build` on every push and PR to `main`
- Updated `docs/ARCHITECTURE.md` — removed non-existent tables (`run_observations`, `run_metric_snapshots`), corrected frontend port

---
