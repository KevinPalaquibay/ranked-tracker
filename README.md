# Ranked-Tracker

Tracks a squad's Apex Legends ranked points (RP) live during play sessions. It detects sessions and games, guesses how deep each match is going ("probably in final zone") and scores those guesses against the RP that follows. It comments in your own voice, and serves everything to a live page, Grafana, Discord and AI assistants over MCP. Java 25, Spring Boot 4, Postgres. It deploys through [PatchDay](https://github.com/KevinPalaquibay/patchday).

```
Apex Legends Status API
        │  every 30 s, rate-limited, retried
        ▼
 rt-poller (1 replica) ── raw readings ──► Postgres ◄── rt-api (N replicas)
   engine: sessions, games,            rp_snapshots         REST · live page (SSE)
   guesses, commentary                 sessions, games      MCP tools · /metrics
        │                              predictions          ▲
        └──── NOTIFY rt_live ──────────────────────────────►┘ LISTEN → browsers
        └──── Discord bot, Claude (Spring AI)
```

See [docs/DESIGN.md](docs/DESIGN.md) for every component and why it was chosen.

## Run it on your Mac

You need Docker Desktop (already installed for PatchDay) and a Java 25 JDK.

**Tab 1 (ranked-tracker).** Check whether you have Java:

```
java -version
```

If that fails or prints a version below 25, install Temurin 25:

```
brew install --cask temurin@25
```

Unzip the project into your home folder and open it:

```
unzip ~/Downloads/Ranked-Tracker.zip -d ~
```

```
cd ~/Ranked-Tracker
```

```
code .
```

Create your `.env`, then open it and fill in `APEX_API_KEY`. Use the new key after resetting the old one.

```
make env
```

Start Postgres, Prometheus and Grafana:

```
make up
```

Run the tests. The first run downloads Gradle and the dependencies, which takes a few minutes. The integration test starts its own Postgres in Docker.

```
make test
```

Start the app. It keeps running in this tab.

```
make run
```

**Tab 2 (ranked-tracker commands).** Check it from a second tab:

```
cd ~/Ranked-Tracker
```

```
curl -s localhost:8000/readyz
```

```
curl -s localhost:8000/api/status
```

```
curl -s localhost:8000/metrics | grep -E "^(rt_player_rp|http_requests_total)"
```

Then open:

- Live page: http://localhost:8000
- Grafana: http://localhost:3000 (dashboard "Ranked-Tracker")
- Prometheus: http://localhost:9090

## Import probe recordings

The probe (`tools/probe.py`) records sessions to `data/raw/*_raw.jsonl` with no dependencies. To load recordings and rebuild every session, game and guess from them (safe to repeat), point `DIR` at the folder holding them. For recordings made in `~/squad-tracker`, run this in Tab 2:

```
make import DIR=$HOME/squad-tracker/data/raw
```

To record a new session with the probe instead of the app:

```
make probe
```

## Label games from your photos

Each end-of-match photo becomes ground truth: placement beats the RP rule when scoring guesses. Find the game key with `curl -s localhost:8000/api/games`, then:

```
curl -s -X POST localhost:8000/api/games/label -H "Content-Type: application/json" -d '{"player":"StabbedZombie","gameKey":"PASTE_GAME_KEY","placement":2,"kills":3}'
```

## Turn on commentary in your voice

1. Edit `src/main/resources/voice/style-guide.md` and `lines.txt`, or keep private copies in a folder set by `RT_VOICE_DIR`.
2. In `.env`, set `RT_CHAT_PROVIDER=anthropic` and `ANTHROPIC_API_KEY`.
3. Restart `make run`. Lines that fail the guardrails fall back to templates. The page marks them "template".

## Discord (optional)

Create a bot in the Discord Developer Portal, invite it to your server with the "Send Messages" permission, and copy the target channel's ID (enable Developer Mode, then right-click the channel and choose Copy Channel ID). Put both in `.env` as `DISCORD_BOT_TOKEN` and `DISCORD_CHANNEL_ID`.

## Connect an AI assistant (MCP)

The squad MCP server runs at `/mcp` (Streamable HTTP, read-only tools). For Claude Code:

```
claude mcp add --transport http ranked-tracker http://localhost:8000/mcp
```

Then ask: "how did the squad do tonight?" or "why was my last hour so bad?"

## Endpoints

| Path | What |
|---|---|
| `/` | live page |
| `/api/status` | everyone's live state, accuracy, latest commentary |
| `/api/recap` | each player's latest session (the shareable snapshot) |
| `/api/compare?hours=24` | squad comparison |
| `/api/games`, `/api/guesses`, `/api/sessions`, `/api/accuracy` | history |
| `/api/live/stream` | Server-Sent Events |
| `POST /api/games/label` | attach a photo's placement/kills to a game |
| `/mcp` | MCP server |
| `/metrics`, `/healthz`, `/readyz` | PatchDay contract |

## Deploy through PatchDay

See [patchday/README.md](patchday/README.md).

## Make targets

`make help` lists them: `env`, `up`, `down`, `run`, `test`, `build`, `image`, `image-bad`, `probe`, `import`, `psql`.
