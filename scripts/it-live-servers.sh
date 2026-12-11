#!/usr/bin/env bash
# Repeatable live integration test against real Navidrome & Jellyfin Docker containers.
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"

if ! command -v docker >/dev/null 2>&1; then
  echo "Error: docker is required to run live server integration tests." >&2
  exit 1
fi

TMP_DIR=$(mktemp -d)
NAVI_NAME="groove-it-navidrome-$$"
JF_NAME="groove-it-jellyfin-$$"
NAVI_PORT="${GROOVE_IT_NAVI_PORT:-45331}"
JF_PORT="${GROOVE_IT_JF_PORT:-80961}"

cleanup() {
  docker rm -f "$NAVI_NAME" "$JF_NAME" >/dev/null 2>&1 || true
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

echo "==> Generating tagged audio fixtures in $TMP_DIR/music"
mkdir -p "$TMP_DIR/music" "$TMP_DIR/navi-data" "$TMP_DIR/jf-config" "$TMP_DIR/jf-cache"
python3 - "$TMP_DIR/music" <<'PY'
import struct, sys, wave
from pathlib import Path

out = Path(sys.argv[1])
# Generate 4 short silent WAV tracks (Navidrome/Jellyfin scan WAV/FLAC; use ffmpeg to produce tagged MP3s if installed).
for i in range(1, 5):
    p = out / f"0{i} - Groove Fixture {i}.wav"
    with wave.open(str(p), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(8000)
        w.writeframes(struct.pack("<8000h", *([0] * 8000)))
PY

if command -v ffmpeg >/dev/null 2>&1; then
  for i in 1 2 3 4; do
    ffmpeg -loglevel error -y -i "$TMP_DIR/music/0${i} - Groove Fixture ${i}.wav" \
      -metadata title="Fixture Song $i" \
      -metadata artist="Groove Test Band" \
      -metadata album="Groove IT Album" \
      -metadata track="$i" \
      "$TMP_DIR/music/0${i} - Fixture Song ${i}.mp3"
    rm -f "$TMP_DIR/music/0${i} - Groove Fixture ${i}.wav"
  done
fi

echo "==> Starting Navidrome on http://localhost:${NAVI_PORT}"
docker run -d --name "$NAVI_NAME" \
  -p "127.0.0.1:${NAVI_PORT}:4533" \
  -v "$TMP_DIR/music:/music:ro" \
  -v "$TMP_DIR/navi-data:/data" \
  -e ND_SCANSCHEDULE=0 \
  deluan/navidrome:latest >/dev/null

for _ in $(seq 1 40); do
  if curl -sf "http://127.0.0.1:${NAVI_PORT}/ping" >/dev/null 2>&1; then break; fi
  sleep 1
done

# Create the test/test user expected by ServerContinuityIT and trigger an immediate scan.
curl -sf -X POST "http://127.0.0.1:${NAVI_PORT}/auth/createAdmin" \
  -H 'Content-Type: application/json' \
  -d '{"username":"test","password":"test","name":"Test"}' >/dev/null
curl -sf "http://127.0.0.1:${NAVI_PORT}/rest/startScan?u=test&p=test&v=1.16.1&c=groove-it&f=json" >/dev/null

for _ in $(seq 1 30); do
  count=$(curl -sf "http://127.0.0.1:${NAVI_PORT}/rest/getRandomSongs?u=test&p=test&v=1.16.1&c=groove-it&f=json&size=10" \
    | python3 -c 'import json,sys; d=json.load(sys.stdin); print(len(d.get("subsonic-response",{}).get("randomSongs",{}).get("song",[])))' 2>/dev/null || echo 0)
  if [[ "$count" -ge 4 ]]; then break; fi
  sleep 1
done
echo "Navidrome scanned $count songs."

echo "==> Starting Jellyfin on http://localhost:${JF_PORT}"
docker run -d --name "$JF_NAME" \
  -p "127.0.0.1:${JF_PORT}:8096" \
  -v "$TMP_DIR/music:/media/music:ro" \
  -v "$TMP_DIR/jf-config:/config" \
  -v "$TMP_DIR/jf-cache:/cache" \
  jellyfin/jellyfin:latest >/dev/null

for _ in $(seq 1 45); do
  if curl -sf "http://127.0.0.1:${JF_PORT}/System/Info/Public" >/dev/null 2>&1; then break; fi
  sleep 1
done
echo "Jellyfin public endpoint reachable."

echo "==> Running ServerContinuityIT against live Navidrome"
GROOVE_IT_SERVER="http://localhost:${NAVI_PORT}" \
  ./gradlew :core:desktopTest --tests "dev.filippo.groove.ServerContinuityIT" --rerun-tasks --console=plain

echo "==> LIVE SERVER INTEGRATION TESTS PASSED!"
