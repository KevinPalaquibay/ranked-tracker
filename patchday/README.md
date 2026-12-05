# Deploying Ranked-Tracker through PatchDay

Ranked-Tracker builds its own image (`make image` in this repo). PatchDay deploys it by tag, with the same canary rollouts, checks and rollbacks as the Python apps.

## What the patch changes

`ranked-tracker-onboarding.patch` applies cleanly to PatchDay `main` at `88ef1fa`. It has two parts.

**The app** (`apps/ranked-tracker/`, also readable in `apps-ranked-tracker/` here):

| File | Purpose |
|---|---|
| `services/rt-api/service.yaml` | web service: canary + error_rate, p99, restarts (no node port; see below) |
| `services/rt-poller/service.yaml` | worker: rolling + restarts, 429 rate, parse errors |
| `helm/env-*.yaml`, `helm/rt-*.yaml` | replicas, roles, DB URL, secrets, JVM-sized resources |
| `k8s/postgres.yaml` | Postgres 17 in `patchday-infra`, one database per environment |
| `dashboards/ranked-tracker.json` | Grafana dashboard (loaded by `make monitoring`) |

**Small, generic platform changes.** These go in the bullets honestly: PatchDay needed a few generic changes, not zero.

| Script | Change |
|---|---|
| `build.sh` | `build: external` services aren't built by PatchDay. Bulk builds skip them; naming one checks its image exists. |
| `load.sh` | Bulk loads skip external services. |
| `deploy-apps.sh` | External services install only with `EXTERNAL_VERSION=<tag>`; also waits for Postgres. |
| `ship.sh` | Apps without `db/migrations` (schema managed by Flyway) skip the MySQL runner. |
| `secrets.sh` | Adds `POSTGRES_PASSWORD`, `ANTHROPIC_API_KEY`, `RT_CHAT_PROVIDER`, `DISCORD_*`, `RT_PLAYERS`. Gamer tags stay in your `.env`, out of the public repo. |
| `env-init.sh`, `.env.example` | Generates `POSTGRES_PASSWORD`; documents the new keys. |

## Steps (after Ranked-Tracker works locally)

**Tab 3 (patchday).** Branch and apply:

```
cd ~/patchday
```

```
git checkout -b ranked-tracker-onboarding
```

```
git apply ~/Ranked-Tracker/patchday/ranked-tracker-onboarding.patch
```

```
make env
```

Open PatchDay's `.env` and set `RT_PLAYERS`, plus the optional `RT_CHAT_PROVIDER` and `DISCORD_*` keys. Then refresh the secrets:

```
make secrets
```

**Tab 2 (ranked-tracker).** Build the image tagged with Ranked-Tracker's commit:

```
make image
```

```
git rev-parse --short HEAD
```

**Tab 3 (patchday).** Replace `RT_SHA` with the hash printed above in each command:

```
scripts/load.sh RT_SHA rt-api rt-poller
```

```
bin/pdctl service register apps/ranked-tracker/services/rt-api/service.yaml
```

```
bin/pdctl service register apps/ranked-tracker/services/rt-poller/service.yaml
```

```
EXTERNAL_VERSION=RT_SHA make deploy-apps
```

Later releases go through the canary:

```
make deploy SERVICE=rt-api VERSION=NEW_RT_SHA
```

## The demo: a bad Java release rolled back

**Tab 2 (ranked-tracker):**

```
make image-bad NAME=500-on-status
```

**Tab 3 (patchday)**, with the tag it printed:

```
make deploy SERVICE=rt-api VERSION=RT_SHA-500-on-status
```

The canary answers `/api/status` with 500s, PatchDay's `error_rate` check fails against stable, and the release rolls back. The check needs traffic spread across the pods, so it has to come from inside the cluster through the Service. A port-forward pins one pod, so it won't do. Start a traffic pod before the deploy (**Tab 4**):

```
kubectl -n patchday-prod run rt-traffic --image=curlimages/curl --restart=Never -- sh -c "while true; do curl -s -o /dev/null http://rt-api/api/status; sleep 0.2; done"
```

Remove it afterwards:

```
kubectl -n patchday-prod delete pod rt-traffic
```

## Opening the deployed app

kind's host ports are all taken (30081 profiles, 30082 leaderboard), so use a port-forward. That's fine for looking at the page, though not for canary traffic.

```
kubectl -n patchday-prod port-forward svc/rt-api 8081:80
```

Then open http://localhost:8081.
