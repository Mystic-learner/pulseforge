# Changelog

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
