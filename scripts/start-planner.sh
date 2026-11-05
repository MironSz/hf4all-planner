#!/usr/bin/env bash
# Start hf4all-planner under nohup. Optional arg: port (default 80).
# Debug endpoints intentionally OFF (omits -Dserver.debug.endpoints.allow).
set -eu

PORT="${1:-80}"
DIR=/home/miron/planner/hf4all-planner
cd "$DIR"

# Append (>>) so restarts don't wipe the prior log; a dated banner delimits runs.
echo "=== $(date '+%Y-%m-%d %H:%M:%S') :: starting server on :$PORT ===" >> "$DIR/planner.log"
nohup mvn -q exec:java@run -Dexec.args="$PORT" \
      >> "$DIR/planner.log" 2>&1 < /dev/null &
disown || true

echo "started pid=$! on port $PORT (log: $DIR/planner.log)"
