# Design

Ranked-Tracker keeps every raw API reading and derives everything else from it with a pure, deterministic engine. Most decisions follow from that.

## Stages (the build plan from the brief)

| Stage | What it adds | Main files |
|---|---|---|
| 1. Tracker core | Poll, store raw readings idempotently, metrics | `apex/ApexClient`, `apex/ApexParser`, `store/SnapshotRepository`, `track/TrackerService`, `metrics/*`, `db/migration/V1__schema.sql` |
| 2. Sessions and squad | Session and game detection, squad grouping, comparison | `domain/TrackerEngine`, `domain/SquadGrouper`, `store/QueryRepository`, `api/SquadQueries` |
| 3. Live view | Live page over SSE, Postgres LISTEN/NOTIFY, Grafana | `live/*`, `static/index.html`, `observability/` |
| 4. Commentary | Guesses, scoring, voice, guardrails, Discord | `domain/EmpiricalForecaster`, `domain/PredictionScorer`, `commentary/*` |
| 5. Squad MCP server | Read-only tools for assistants | `mcp/*` |
| 6. Ship through PatchDay | Image, Helm values, service.yaml, platform patch | `Dockerfile`, `patchday/` |

## Components and why

| Component | Choice | Why |
|---|---|---|
| Language | Java 25 (LTS), records, sealed interfaces, pattern-matching `switch` | Fills the Java gap; sealed events make every `switch` over them checked by the compiler. |
| Framework | Spring Boot 4.1 | The Java backend default; actuator gives health and metrics for the PatchDay contract. |
| Build | Gradle (Kotlin DSL) with a toolchain | Kotlin DSL eases the Kotlin variant; the toolchain pins Java 25 on any machine. |
| Database | Postgres 17, plain SQL through `JdbcClient`, Flyway | Upserts and idempotency need exact SQL (`ON CONFLICT`), which an ORM hides. Postgres-only features used on purpose: partial unique index (one open session per player), `DISTINCT ON`, `jsonb`, `LISTEN/NOTIFY`. |
| Source of truth | `rp_snapshots`: every full API response as `jsonb` | The API only reports the present. Keeping raw readings means rules can change later and history is rebuilt (`make import`), like event sourcing. |
| Idempotency | Unique `(player, poll tick)` + `ON CONFLICT DO NOTHING`; deterministic session, game and prediction keys + upserts | Retries, restarts, replays and even a second poller converge on the same rows (PatchDay lesson: the 4-replica duplicates). |
| Engine | Pure Java, no clock, no I/O | Same input, same events: unit-testable without Spring and safe to replay after a crash. |
| Game detection | "Stable RP, out of the match, differs from baseline" | Entry-cost dips during a match and half-applied updates don't count as games. Works with or without the realtime block. |
| Roles | One image, `RT_ROLE=poller` (1 replica, Recreate) and `RT_ROLE=api` (N replicas) | Single writer for the rate-limited API; the stateless API can be canaried by PatchDay. |
| Live fan-out | Postgres `NOTIFY` → each API pod `LISTEN`s → SSE to browsers | No broker to run. Trade-off: fire-and-forget; the page refetches state on reconnect. The Kafka variant replaces exactly this. |
| HTTP client | JDK `HttpClient` + own token bucket + backoff honouring `Retry-After` | Small and fully testable against a local server. Resilience4j's Boot 4 support lagged, and the needs are tiny. |
| Guess model | Empirical survival curve of match durations + Beta(1,1) for the final-zone claim, with a 2–20 minute prior | Explainable with a few dozen games and scored with accuracy and Brier score against a base-rate baseline. A neural net would be a black box on this little data. |
| Commentary | Spring AI `ChatClient` (Claude) behind a `VoiceModel` interface; template fallback | Model swappable by config (the fine-tuned local model is the AI/ML variant). |
| Guardrails | Facts-only prompt, truncation check, number grounding check, no mass pings, dedupe key before publishing | The model can't invent stats or post twice; PatchDay's explainer rules, plus a check that every number came from the facts. |
| MCP | Spring AI MCP server, Streamable HTTP at `/mcp`, read-only tools | Same guardrail as PatchDay: agents can look but not change. Labelling stays a human REST call. |
| Metrics | Hand-rolled `http_requests_total` / `http_request_duration_seconds` with PatchDay's labels and buckets; business gauges | PatchDay's canary checks work unchanged on a Java service. SSE and MCP streams are excluded so they don't distort p99. |
| Chat | JDA bot, lazy connect | A Discord outage can't stop the tracker starting. |

## Rules and thresholds

All in `application.yml` under `rt.engine`, as placeholders to tune from real sessions:

- Session ends after 30 min with no match and no RP change; split at 6 h.
- A non-ranked game: out of the match 4 min with RP unchanged.
- Forecasts at 5, 10 and 14 minutes of match time; the final-zone claim at 17 minutes.
- Without realtime data, match time is estimated from the time since the last game minus 90 s.
- A guess counts as right when the game gains at least 75 RP, or when a photo label says top 2.
- Squad games: results from different players within 3 minutes.
- Jumps over 1000 RP are adjustments (season reset, glitch), never games. (400 dropped a real +418 promotion game.)

## Known limits

- On PS4 the API's realtime block is junk (always "inMatch" and offline, timestamp restamped per request), so match state is ignored unless the player shows online, and games are detected from RP alone. The match clock for guesses is therefore estimated from the time since the last game, which includes queue time.
- "In a match" can include spectating after a wipe; that uncertainty is why the final-zone claim has a confidence learned from outcomes.
- NOTIFY events are not stored; a browser reconnecting refetches current state but doesn't replay missed lines (they are in `/api/status`).
- The planner's memory of open sessions isn't rebuilt after a poller restart, so a session that spans a restart may not get its summary line.
- PatchDay's migration checker scans MySQL migrations only; Flyway migrations here must stay expand-only by convention (add columns, never rename in place).
