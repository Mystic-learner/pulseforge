# PulseForge Architecture

## System Overview

```
┌─────────────────────────────────────────────────────────────────────┐
│                         Browser (port 5173)                         │
│                                                                     │
│   ┌──────────────┐  ┌──────────────┐  ┌──────────────────────────┐ │
│   │   Overview   │  │  Configure   │  │  Report / Compare / SLO  │ │
│   └──────────────┘  └──────────────┘  └──────────────────────────┘ │
│                  React 19 · Vite · Tailwind · Recharts              │
└───────────────────────────┬─────────────────────────────────────────┘
                            │  REST + SSE (port 8080)
                            ▼
┌─────────────────────────────────────────────────────────────────────┐
│                   Spring Boot 3 API  (port 8080)                    │
│                                                                     │
│  POST /api/runs          → create run, validate payload             │
│  POST /api/runs/:id/start → confirm & hand off to worker            │
│  GET  /api/runs/:id/events → SSE stream of live metrics             │
│  GET  /api/runs/:id/analysis → rule-based / AI recommendation       │
│  GET  /api/health        → liveness probe                           │
│  GET  /swagger-ui.html   → interactive docs                         │
│                                                                     │
│  ┌──────────────────┐    ┌──────────────────────────────────────┐  │
│  │  Request guard   │    │  Virtual-thread worker               │  │
│  │  · HTTP(S) only  │    │  · fires real HTTP requests          │  │
│  │  · ≤ 500 VUs     │    │  · captures timestamps + statuses    │  │
│  │  · ≤ 600s        │    │  · derives p50/p95/p99/throughput    │  │
│  │  · confirm=true  │    │  · (JMeter adapter slot)             │  │
│  └──────────────────┘    └──────────────┬─────────────────────┘  │
│                                          │  HTTP requests           │
└─────────────┬────────────────────────────┼────────────────────────-┘
              │ JDBC                       │
              ▼                            ▼
┌─────────────────────────┐  ┌─────────────────────────────────────┐
│  PostgreSQL + TimescaleDB│  │        Demo Service  (port 8081)   │
│       (port 5432)        │  │                                     │
│                          │  │  GET /api/checkout      ~  80ms     │
│  runs                    │  │  GET /api/n-plus-one    ~ 640ms     │
│  run_observations        │  │  GET /api/slow-external ~ 180ms     │
│  run_metric_snapshots    │  │  GET /api/inefficient   ~ 240ms     │
│  (time-series indexed)   │  │  GET /api/pool-exhaustion 400ms 503 │
└─────────────────────────┘  └─────────────────────────────────────┘
```

## Component Map

| Component | Location | Stack | Port |
|---|---|---|---|
| Frontend | `client/` | React 19, Vite, Tailwind, Recharts, Wouter | 5173 |
| API | `backend-java/` | Java 21, Spring Boot 3, virtual threads | 8080 |
| Demo target | `demo-service/` | Plain Java `HttpServer` | 8081 |
| Database | Docker (`timescale/timescaledb`) | PostgreSQL 16 + TimescaleDB | 5432 |

## Data Flow — Single Load Test

```
User clicks "Confirm & run"
        │
        ▼
POST /api/runs          → run row created (status: QUEUED)
        │
        ▼
POST /api/runs/:id/start?confirm=true
        │
        ▼
Virtual-thread worker starts
        │  fires N concurrent HTTP requests
        ├──────────────────────────────────► Demo Service endpoint
        │  ◄──── response (latency + status)
        │
        ▼
Per-response observation recorded in DB
        │
        ▼
Aggregate snapshot computed
(p50 / p95 / p99 / throughput / error rate)
        │
        ├──► SSE stream → browser updates live charts
        │
        ▼
Worker finishes → status: COMPLETED
        │
        ▼
GET /api/runs/:id/analysis
        │
        ▼
Rule engine evaluates Metrics record
(cites only real observed values)
        │
        ▼
Recommendation displayed in Performance Report
```

## Demo Service — Intentional Failure Modes

```
/api/checkout          ──── 1× DB_LATENCY (80ms)   ──── 200  baseline
/api/n-plus-one        ──── 8× DB_LATENCY (640ms)  ──── 200  N+1 queries
/api/slow-external     ──── 1× EXT_LATENCY (180ms) ──── 200  downstream block
/api/inefficient       ──── 3× DB_LATENCY (240ms)  ──── 200  redundant work
/api/pool-exhaustion   ──── 5× DB_LATENCY (400ms)  ──── 503  no connections left
```

Latency knobs: `DEMO_DB_LATENCY_MS` (default 80) and `DEMO_EXTERNAL_LATENCY_MS` (default 180) in `docker-compose.yml`.

## Safety Guardrails

- Targets must be HTTP or HTTPS — no file/internal schemes
- Maximum 500 virtual users per run
- Maximum 600 seconds duration
- Every test start requires `confirm=true` — no accidental fires
- AI recommendations cite only the structured `Metrics` record — no fabricated values
- Secrets are never returned in run snapshots or frontend payloads

## Deployment (Docker Compose)

```
docker compose up --build
```

```
postgres     timescale/timescaledb:latest-pg16   :5432
api          ./backend-java  (Maven build)        :8080  depends on postgres + demo-service
demo-service ./demo-service  (javac single file)  :8081
```

Frontend runs outside Docker: `pnpm install && pnpm dev` → `http://localhost:5173`
