# Changelog

## 0.2.0: first-session hardening

Fixes from the first real session (Dec 3, 2026: 11 squad games, 3 players, 9 checked against end-of-match screens). Each has a regression test.

- **Apex API returned HTTP 406 for every request.** The client sent `Accept: application/json`, which the API rejects. It now sends no `Accept` header and a named `User-Agent`, and uses the documented domain `api.apexlegendsstatus.com`.
- **PS4 match state is junk.** Every reading said `inMatch` and offline at once, and the state timestamp was restamped on each request. Match state now counts only when the player is online; otherwise games are detected from RP changes (verified: detected RP matched all 9 photographed games).
- **A promotion game was dropped.** +418 RP (Gold 1 to Platinum 4) exceeded the 400 "season reset" cap. The cap is now 1000; rebuilding from stored readings recovered the game.
- **Commentary died before its fallback.** With the chat model off, Spring AI still registers `chatClientBuilder`, and asking for it threw. `available()` now returns false for provider `none` and never throws.
- **Polls skipped about 1 slot in 6.** Fixed-delay scheduling drifted by each poll's duration. Polls now run at a fixed rate aligned to the clock.

## 0.1.0

Initial build: tracker core, sessions and squad grouping, live page over SSE with Postgres LISTEN/NOTIFY, guesses with scoring, commentary with guardrails, squad MCP server, PatchDay onboarding.
