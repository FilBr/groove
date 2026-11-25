#!/bin/zsh
# Usage: bench.sh <page> [ENV=1 ...]; relaunches Navi Player with the scroll benchmark and samples WindowServer.
T=${TMPDIR:-/tmp}
cd "$(dirname "$0")/.."
page=$1; shift
envs=(--env NAVI_BENCH=$page); for e in "$@"; do envs+=(--env $e); done
: > $T/mac.log
pkill -f "build/Navi Player.app/Contents/MacOS"; sleep 2
open $envs --stdout $T/mac.log --stderr $T/mac.err macApp/build/"Navi Player.app"
ws=$(pgrep -x WindowServer)
avg() { top -l $1 -s 1 -pid $ws -stats cpu | grep -E "^[0-9.]+$" | tail -$(($1-1)) | awk '{s+=$1} END {printf "%.0f%%", s/NR}'; }
sleep 7; idle=$(avg 4)
sleep 0.5; scrolling=$(avg 7)
sleep 2
echo "WindowServer idle $idle, scrolling $scrolling | $(grep -a "NaviBench" $T/mac.log | cut -c11-)"
