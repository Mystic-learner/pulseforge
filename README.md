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
| Live SSE streaming | Planned (feature 3) |
| Per-second sample table | Planned (feature 4) |
| Breaking-point finder | Planned (feature 5) |
| SLO evaluation | Planned (feature 6) |
| AI-backed analysis | Planned (future) |

## Quick start

**Prerequisites:** Java 21, Maven, Node.js 20+, pnpm, Docker Desktop.

```bash
# Terminal 1 — backend + database + demo service
docker compose up --build

# Terminal 2 — frontend
pnpm install && pnpm dev
```

Open the Vite URL (default `http://localhost:5173`).

## How it works

1. Go to **Test configuration** and enter a target URL, pick a pattern (baseline, ramp-up, or spike), and set virtual users and duration.
2. Click **Confirm & run**. The Spring Boot worker fires real HTTP requests using Java 21 virtual threads.
3. After the run completes, **Performance report** shows p50/p95/p99 latency, throughput, error rate, and a rule-based recommendation that cites only measured values.

## Demo endpoints

The demo service runs on `http://localhost:8081` and exposes intentionally problematic endpoints:

| Endpoint | Behaviour |
|---|---|
| `/api/checkout` | Baseline — one DB query (~80 ms) |
| `/api/n-plus-one` | 8 sequential DB queries (~640 ms) |
| `/api/slow-external` | Downstream call (~180 ms) |
| `/api/inefficient` | 3× redundant work (~240 ms) |
| `/api/pool-exhaustion` | Pool exhausted, returns 503 (~400 ms) |

Latency is controlled by `DEMO_DB_LATENCY_MS` and `DEMO_EXTERNAL_LATENCY_MS` in `docker-compose.yml`.

## API

The Spring Boot API runs on port 8080. Swagger UI is at `http://localhost:8080/swagger-ui.html`.

| Endpoint | Description |
|---|---|
| `GET /api/health` | Liveness probe |
| `GET /api/runs` | List all runs, newest first |
| `POST /api/runs` | Create a run |
| `POST /api/runs/{id}/start?confirm=true` | Start a queued run |
| `GET /api/runs/{id}` | Get a single run |
| `GET /api/runs/{id}/analysis` | Rule-based diagnosis for a completed run |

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
2. Full test form (users, duration, method, headers, body, all patterns in the worker)
3. Live SSE streaming — chart draws a real line during a run
4. Per-second sample table — reopening an old run redraws its full chart
5. Breaking-point finder — step up VUs until SLO breaks
6. Real SLO evaluation — PASS / FAIL / NO DATA verdict
7. Evidence report — exports as JSON and HTML
8. Run comparison with regression flag
