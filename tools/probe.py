"""Standalone probe: polls the Apex API for the squad and appends every full response to
data/raw/<start>_raw.jsonl (plus a small _summary.jsonl). No dependencies beyond Python 3.
The Java app imports these files with `make import`. Usage: python3 tools/probe.py [GamerTag:PS4 ...]
"""

import datetime
import json
import os
import pathlib
import sys
import time
import urllib.parse
import urllib.request

KEY = os.environ["APEX_API_KEY"]
ARGS = sys.argv[1:] or [p.strip() for p in os.environ.get("RT_PLAYERS", "").split(",") if p.strip()]
if not ARGS:
    sys.exit("pass players as GamerTag:PS4 arguments or set RT_PLAYERS in .env")
PLAYERS = [arg.rsplit(":", 1) for arg in ARGS]
INTERVAL = int(os.environ.get("PROBE_INTERVAL", "30"))
DATA = pathlib.Path(os.environ.get("PROBE_DIR", "data/raw"))
DATA.mkdir(parents=True, exist_ok=True)
STAMP = datetime.datetime.now().strftime("%Y-%m-%d_%H%M")
RAW = DATA / f"{STAMP}_raw.jsonl"
SUMMARY = DATA / f"{STAMP}_summary.jsonl"


def fetch(name, platform):
    query = urllib.parse.urlencode({"player": name, "platform": platform})
    req = urllib.request.Request(
        f"https://api.apexlegendsstatus.com/bridge?{query}",
        headers={"Authorization": KEY},
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.load(resp), resp.headers.get("X-Current-Rate")


def append(path, row):
    with open(path, "a") as f:
        f.write(json.dumps(row) + "\n")


print(f"writing {RAW} and {SUMMARY}, Ctrl+C to stop")
while True:
    for name, platform in PLAYERS:
        at = datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds")
        row = {"at": at, "player": name, "platform": platform}
        try:
            data, rate = fetch(name, platform)
            append(RAW, {**row, "rate": rate, "response": data})
            rank = data.get("global", {}).get("rank", {})
            row.update(
                rp=rank.get("rankScore"),
                rank=rank.get("rankName"),
                div=rank.get("rankDiv"),
                realtime=data.get("realtime"),
            )
        except Exception as exc:
            row["error"] = str(exc)[:200]
        append(SUMMARY, row)
        state = (row.get("realtime") or {}).get("currentStateAsText")
        print(at, name, row.get("rp"), state, row.get("error", ""))
        time.sleep(2.5)
    time.sleep(max(0, INTERVAL - 2.5 * len(PLAYERS)))
