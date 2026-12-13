# PulseForge

An API load testing tool. Point it at any HTTP endpoint, run a test, and get p95/p99 latency, throughput, error rate, an evidence-based report, and a regression verdict against a previous run — all from real observed responses.

## Status

| Area | State |
|---|---|
| Docker Compose (PostgreSQL + Spring Boot API + demo service) | Working |
| Load test execution (real HTTP, virtual threads) | Working |
| Ramp-up and spike patterns | Working |
| Run history and metrics persistence | Working |
| Crash recovery (stuck RUNNING → FAILED on restart) | Working |
| Live SSE streaming | Working |
| Per-second sample table | Working |
| Breaking-point finder (staircase, SLO evaluation) | Working |
| Named SLO profiles + per-run verdict (PASS / FAIL / NO_DATA) | Working |
| Evidence report (JSON, HTML, Markdown exports) | Working |
| Run comparison with regression verdict + confidence | Working |
| Baselines (mark a run as the reference for its test) | Working |
| Custom URL targets (any HTTP/HTTPS endpoint) | Working |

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

### Load test
1. Go to **Configure**, select **Load test**. Toggle **Demo** to pick a preset endpoint, or **Custom URL** to test any HTTP/HTTPS target.
2. Pick a crowd shape (baseline, ramp-up, spike), set virtual users and duration, optionally attach an SLO, then click **Confirm & run**.
3. The Spring Boot worker fires real HTTP requests using Java 21 virtual threads. Per-second samples stream live to the browser over SSE.
4. After the run, the **Run detail** page shows a live chart, verdict badge, and links to the full evidence report.

### Breaking-point finder
1. Select **Breaking-point finder** in Configure. Set the staircase (startUsers → maxUsers), step timing, SLO thresholds, and confirmation count.
2. The worker steps up VUs one staircase step at a time — warmup, then measure — and evaluates the SLO after each step.
3. After `confirmSteps` consecutive failures the run stops. The detail page shows a staircase chart coloured by verdict and the breaking-point VU count.

### Evidence report
Every finished run has a report at `/runs/:id/report` with:
- **Findings** — up to 9 named findings (latency trend, tail latency, load sensitivity, saturation, errors, SLO verdict, and more). Each finding cites only numbers that appear in the data.
- **Charts** — latency over time (p50/p95/p99), throughput, users, errors — with an SLO budget line when one is set.
- **Error breakdown** — 4xx, 5xx, and network failures, with the second errors first appeared.
- **Exports** — Download JSON, Download HTML (self-contained, offline-capable), Copy Markdown (for PR comments), Print.

### Run comparison
1. Open **Compare**, pick a baseline run and a current run (or click **Use baseline** to load the marked reference automatically).
2. PulseForge checks comparability first — same method, path, body, users, pattern, and duration. Incompatible pairs get `INCONCLUSIVE` with a reason; mismatches that lower confidence become warnings.
3. The result is **REGRESSION**, **IMPROVEMENT**, **NO CHANGE**, or **INCONCLUSIVE**, with a confidence level (HIGH / MEDIUM / LOW) based on probability of superiority for latency and a two-proportion z-score for error rate.
4. The overlay chart plots both runs' per-second p95 on the same axis. The URL carries both run IDs so a comparison can be shared.

Mark any completed run as the **baseline** for its test from the run detail page (★). At most one baseline per test fingerprint.

## Demo endpoints

The demo service runs on `http://localhost:8081` (Docker) and exposes intentionally problematic endpoints:

| Endpoint | Behaviour |
|---|---|
| `/api/checkout` | Baseline — one DB query (~80 ms) |
| `/api/n-plus-one` | 8 sequential DB queries (~640 ms) |
| `/api/slow-external` | Downstream call (~180 ms) |
| `/api/inefficient` | 3× redundant work (~240 ms) |
| `/api/pool-exhaustion` | Pool exhausted, returns 503 (~400 ms) |
| `/api/capacity` | Capacity-limited — sheds 503 above a VU threshold |

Latency is controlled by `DEMO_DB_LATENCY_MS` and `DEMO_EXTERNAL_LATENCY_MS` in `docker-compose.yml`. The capacity endpoint is tuned by `DEMO_CAPACITY` (default 20), `DEMO_SERVICE_MS` (default 50 ms), and `DEMO_QUEUE` (default 40).

## Custom targets

The **Custom URL** toggle on the Configure page accepts any HTTP/HTTPS endpoint. A **Skip TLS verification** checkbox appears for `https://` URLs — useful for self-signed certificates on dev or staging servers (do not use on production).

The backend flag `pulseforge.allow-any-host` is `true` by default in Docker Compose. `169.254.x.x` link-local and cloud-metadata addresses are always blocked regardless of this flag.

## API

The Spring Boot API runs on port 8080. Swagger UI is at `http://localhost:8080/swagger-ui.html`.

| Endpoint | Description |
|---|---|
| `GET /api/health` | Liveness probe |
| `GET /api/runs` | List all runs, newest first (paged) |
| `POST /api/runs` | Create a run (`stepPlan` for breaking-point, `sloProfileId` or `slo*` fields for SLO) |
| `POST /api/runs/{id}/start?confirm=true` | Start a queued run |
| `POST /api/runs/{id}/stop` | Cancel a running run |
| `DELETE /api/runs/{id}` | Delete a run and its samples |
| `GET /api/runs/{id}` | Get a single run |
| `GET /api/runs/{id}/events` | SSE stream — `sample`, `step`, `status`, `done` events |
| `GET /api/runs/{id}/samples` | Per-second samples JSON |
| `GET /api/runs/{id}/samples.csv` | Per-second samples CSV download |
| `GET /api/runs/{id}/steps` | Step verdicts + plan + outcome for breaking-point runs |
| `GET /api/runs/{id}/analysis` | Rule-based diagnosis (legacy; delegates to report engine) |
| `GET /api/runs/{id}/report` | Full evidence report JSON |
| `GET /api/runs/{id}/report.html` | Self-contained HTML report (`?download=true` to download) |
| `GET /api/runs/{id}/report.md` | Markdown summary for PR comments |
| `GET /api/runs/{id}/history` | Up to 20 comparable finished runs for this test |
| `PUT /api/runs/{id}/baseline` | Mark run as baseline for its test fingerprint |
| `DELETE /api/runs/{id}/baseline` | Clear baseline flag |
| `GET /api/compare?baseline=&current=` | Compare two runs (threshold params optional) |
| `GET /api/compare/baseline?current=` | Compare against the baseline for the current run's test |
| `GET /api/verdict` | Per-run SLO verdict + per-second timeline |
| `POST /api/verdict/what-if` | Re-grade a run against different SLO thresholds |
| `GET /api/slo-profiles` | List SLO profiles |
| `POST /api/slo-profiles` | Create an SLO profile |
| `PUT /api/slo-profiles/{id}` | Update an SLO profile |
| `DELETE /api/slo-profiles/{id}` | Delete an SLO profile |
| `POST /api/slo-profiles/{id}/default` | Set as default profile |
| `GET /api/slo-profiles/{id}/preview` | Grade last 5 completed runs against this profile |
| `GET /api/patterns/preview` | VU schedule preview for a pattern |

## Safety

- Only HTTP(S) targets are accepted.
- Link-local addresses (`169.254.x.x`, cloud metadata) are always blocked.
- Authorization and Cookie headers are masked — values are never stored or logged.
- Request body and header values are never included in reports or comparison responses.
- URL query values are redacted in HTML and Markdown exports (`?token=•••`).
- Maximum 500 virtual users and 600 seconds per run.
- Every test requires `confirm=true` — there is no accidental start.
- If the server crashes mid-run, the run is marked `FAILED` on next startup.

## Tests

```bash
# Backend (202 tests)
cd backend-java && mvn test

# Frontend type check + production build
pnpm check && pnpm build
```

## Deployment

A `render.yaml` blueprint is included. Deploy to [Render](https://render.com) by connecting the repo and creating a new Blueprint.

Three services are created automatically:

| Service | Type | Notes |
|---|---|---|
| `pulseforge-api` | Docker web service | Spring Boot, H2 embedded DB |
| `pulseforge-demo` | Docker web service | Intentionally-degraded demo endpoints |
| `pulseforge-frontend` | Static site | Vite build, served from CDN |

After deployment:
1. Copy the demo service URL (e.g. `https://pulseforge-demo.onrender.com`) and set it as `DEMO_SERVICE_URL` on the API service — **no port, no trailing slash**.
2. Copy the API URL and set it as `VITE_API_BASE_URL` on the frontend service, then trigger a manual redeploy of the frontend.

**Free tier note:** Render spins down free services after 15 minutes of inactivity. Hit the demo service's `/health` endpoint in your browser before running a test to avoid cold-start latency in your first run.

Data is stored in H2's embedded file, which is wiped on each redeploy. This is acceptable for a personal or demo deployment. For persistence, set `SPRING_DATASOURCE_URL` to a PostgreSQL connection string (e.g. from [Neon](https://neon.tech) free tier).

## Roadmap

1. ~~Honest base, crash recovery, UI cleanup~~ — done
2. ~~Full test form (users, duration, method, headers, body, all patterns)~~ — done
3. ~~Live SSE streaming~~ — done
4. ~~Per-second sample persistence and CSV export~~ — done
5. ~~Breaking-point finder~~ — done
6. ~~Named SLO profiles, per-run verdict, what-if grader~~ — done
7. ~~Evidence report (findings engine, JSON / HTML / Markdown exports)~~ — done
8. ~~Run comparison with regression verdict and confidence~~ — done
9. CI gate — post report.md and verdict to a pull request automatically
