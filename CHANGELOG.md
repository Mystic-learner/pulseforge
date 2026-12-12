# Changelog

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
