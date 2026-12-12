# PulseForge

An API load testing tool. Point it at an HTTP endpoint, run a test, and get p95/p99 latency, throughput, error rate, and a rule-based diagnosis — all from real observed responses.

## Status

| Area | State |
|---|---|
| Docker Compose (PostgreSQL + Spring Boot API + demo service) | Working |
| Load test execution (real HTTP, virtual threads) | Working |
| Ramp-up and spike patterns | Working |
| Run history and metrics persistence | Working |
| Crash recovery (stuck RUNNING → FAILED on restart) | Working |
| Performance report + rule-based analysis | Working |
| Run comparison | Working |
| Live SSE streaming | Working |
| Per-second sample table | Working |
| Breaking-point finder (staircase, SLO evaluation) | Working |
| SLO evaluation | Working (bundled with feature 5) |
| Evidence report / AI-backed analysis | Planned |

## Quick start

**Prerequisites:** Java 21, Maven, Node.js 20+, pnpm, Docker Desktop.

```bash
# Terminal 1 — backend + database + demo service
docker compose up --build

# Terminal 2 — frontend
pnpm install && pnpm dev
```

Open `http://localhost:3000`.

## How it works

**Load test:**
1. Go to **Test configuration**, select "Load test", enter a target URL, pick a pattern (baseline, ramp-up, or spike), set virtual users and duration, then click **Confirm & run**.
2. The Spring Boot worker fires real HTTP requests using Java 21 virtual threads.
3. After the run completes, **Performance report** shows p50/p95/p99 latency, throughput, error rate, and a rule-based recommendation that cites only measured values.

**Breaking-point finder:**
1. Select "Breaking-point finder" in Configure. Set the staircase (startUsers → maxUsers in steps of stepUsers), step timing, SLO thresholds (p95 budget, max error rate), and confirmation count.
2. Click **Confirm & run**. The worker steps up VUs one staircase step at a time — warmup, then measure — and evaluates the SLO after each step.
3. After `confirmSteps` consecutive SLO failures, the run stops. The run detail page shows a staircase chart coloured by verdict (green=PASS, red=FAIL) and the breaking-point VU count.

## Demo endpoints

The demo service runs on `http://localhost:8081` and exposes intentionally problematic endpoints:

| Endpoint | Behaviour |
|---|---|
| `/api/checkout` | Baseline — one DB query (~80 ms) |
| `/api/n-plus-one` | 8 sequential DB queries (~640 ms) |
| `/api/slow-external` | Downstream call (~180 ms) |
| `/api/inefficient` | 3× redundant work (~240 ms) |
| `/api/pool-exhaustion` | Pool exhausted, returns 503 (~400 ms) |
| `/api/capacity` | Capacity-limited — sheds 503 at >60 concurrent VUs (default) |

Latency is controlled by `DEMO_DB_LATENCY_MS` and `DEMO_EXTERNAL_LATENCY_MS` in `docker-compose.yml`. The capacity endpoint is tuned by `DEMO_CAPACITY` (default 20), `DEMO_SERVICE_MS` (default 50 ms), and `DEMO_QUEUE` (default 40).

## API

The Spring Boot API runs on port 8080. Swagger UI is at `http://localhost:8080/swagger-ui.html`.

| Endpoint | Description |
|---|---|
| `GET /api/health` | Liveness probe |
| `GET /api/runs` | List all runs, newest first (paged) |
| `POST /api/runs` | Create a run (include `stepPlan` for breaking-point mode) |
| `POST /api/runs/{id}/start?confirm=true` | Start a queued run |
| `POST /api/runs/{id}/stop` | Cancel a running run |
| `DELETE /api/runs/{id}` | Delete a run and its samples |
| `GET /api/runs/{id}` | Get a single run |
| `GET /api/runs/{id}/events` | SSE stream — `sample`, `step`, `status`, `done` events |
| `GET /api/runs/{id}/samples` | Per-second samples JSON |
| `GET /api/runs/{id}/samples.csv` | Per-second samples CSV download |
| `GET /api/runs/{id}/steps` | Step verdicts + plan for breaking-point runs |
| `GET /api/runs/{id}/analysis` | Rule-based diagnosis for a completed run |
| `GET /api/patterns/preview` | VU schedule preview for a pattern |

## Safety

- Only HTTP(S) targets are accepted.
- Link-local addresses (`169.254.x.x`) are always blocked.
- By default only `localhost`, `127.0.0.1`, `demo-service`, and `host.docker.internal` are allowed. Set `pulseforge.allow-any-host=true` to allow external targets.
- Redirects are not followed (a redirect could bypass the allowlist).
- Maximum 500 virtual users and 600 seconds per run.
- Every test requires `confirm=true` — there is no accidental start.
- If the server crashes mid-run, the run is marked `FAILED` with reason `"Interrupted: server restarted during run"` on next startup.

## Tests

```bash
# Backend
cd backend-java && mvn test

# Frontend type check + production build
pnpm check && pnpm build
```

## Roadmap

Features in order of planned delivery:

1. ~~Honest base, crash recovery, UI cleanup~~ — done
2. ~~Full test form (users, duration, method, headers, body, all patterns in the worker)~~ — done
3. ~~Live SSE streaming — chart draws a real line during a run~~ — done
4. ~~Per-second sample table — reopening an old run redraws its full chart~~ — done
5. ~~Breaking-point finder — step up VUs until SLO breaks~~ — done
6. Evidence report — exports as JSON and HTML
7. Run comparison with regression flag
