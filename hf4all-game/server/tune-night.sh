#!/usr/bin/env bash
# The night run of the bot tuning harness (playtests/BOT-TUNING.md section 5): build, then screen -> ascent on the top keys
# -> (1+lambda)-ES, each phase started only while the wall-clock budget lasts, then the held-out gate of tuning/best.json.
# Every phase resumes from tuning/state-<phase>.json, a finished phase does nothing and nothing that tuning/results.csv already
# holds is replayed, so a killed night continues where it stopped; started again with the same --hours it keeps its budget
# (tuning/night-budget, removed when the night ends; delete it, or give other --hours, for a new budget). The budget binds inside
# a phase too (-Dtune.deadline): a search stops before a trial that would start after it, so the night ends at most one trial
# (<= 3 rounds of games) late, then the gate runs. Run from hf4all-game/server in Git Bash:
#
#   ./tune-night.sh [--hours 10] [--seeds 7,11,...] [--screen-seeds 7,11,19,23] [--keys k1,k2,...] [--top 20] [--skip-es] [--dry-run]
#
# --keys limits the screen to those keys (default: all tunable keys); ascent and es take the top --top keys of screen.csv.
# At the end the script prints how tuning/best.json differs from the defaults (key: old -> new).
#
# Extra JVM options for the driver go in TUNE_OPTS (e.g. TUNE_OPTS="-Dtune.parallel=6").
set -euo pipefail

HOURS=10
SEEDS="7,11,19,23,29,31,37,41,43,47,53,59"
SCREEN_SEEDS="7,11,19,23"
TOP=20
KEYS=""
SKIP_ES=0
DRY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --hours) HOURS="$2"; shift 2 ;;
    --seeds) SEEDS="$2"; shift 2 ;;
    --screen-seeds) SCREEN_SEEDS="$2"; shift 2 ;;
    --top) TOP="$2"; shift 2 ;;
    --keys) KEYS="$2"; shift 2 ;;
    --skip-es) SKIP_ES=1; shift ;;
    --dry-run) DRY=1; shift ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
done

cd "$(dirname "$0")"
mkdir -p tuning
LOG="tuning/night-$(date +%Y-%m-%d).log"
START=$(date +%s)
BUDGET=$(awk "BEGIN { printf \"%d\", $HOURS * 3600 }")
BUDGET_FILE=tuning/night-budget
if [ "$DRY" = 0 ]; then
  if [ -f "$BUDGET_FILE" ] && [ "$(cut -d' ' -f1 "$BUDGET_FILE")" = "$HOURS" ]; then
    START=$(cut -d' ' -f2 "$BUDGET_FILE")
    RESUMED=1
  else
    echo "$HOURS $START" > "$BUDGET_FILE"
  fi
fi

# mvnw is broken on this machine (JDK 26 / wrapper): the wrapper's Maven distribution, else Maven from the PATH.
MVN=$(ls "$HOME"/.m2/wrapper/dists/apache-maven-3.9.9-bin/*/apache-maven-3.9.9/bin/mvn.cmd 2>/dev/null | head -1 || true)
[ -n "$MVN" ] || MVN=mvn
GAME_ROOT=$(cd .. && pwd -W 2>/dev/null || pwd)
CP="target/classes;target/gson.jar"
JAVA=(java ${TUNE_OPTS:-} "-Dgame.root=$GAME_ROOT" -cp "$CP" com.hf4all.game.bot.tune.Tune)
# The searches stop at the end of the budget (epoch ms); diff and gate always run.
SEARCH=(java ${TUNE_OPTS:-} "-Dgame.root=$GAME_ROOT" "-Dtune.deadline=$(( (START + BUDGET) * 1000 ))" -cp "$CP" com.hf4all.game.bot.tune.Tune)

say() { echo "$(date '+%F %T') $*" | tee -a "$LOG"; }

run() {
  if [ "$DRY" = 1 ]; then echo "[dry-run] $*"; return 0; fi
  say "> $*"
  MSYS_NO_PATHCONV=1 "$@" 2>&1 | tee -a "$LOG"
  return "${PIPESTATUS[0]}"
}

left() { echo $(( BUDGET - ($(date +%s) - START) )); }

phase() { # phase <name> <command...>: run while the budget lasts
  local name="$1"; shift
  if [ "$DRY" = 0 ] && [ "$(left)" -le 0 ]; then say "budget of $HOURS h used up: $name skipped"; return 0; fi
  say "phase $name ($(( $(left) / 60 )) min of the budget left)"
  run "$@"
}

say "night run: $HOURS h, seeds $SEEDS, screen seeds $SCREEN_SEEDS, screen keys ${KEYS:-all}, top $TOP$([ "$SKIP_ES" = 1 ] && echo ', no es')"
if [ "${RESUMED:-0}" = 1 ]; then say "started again: the budget began $(( ($(date +%s) - START) / 60 )) min ago ($BUDGET_FILE)"; fi
run "$MVN" -o -q -B compile
if [ ! -f target/gson.jar ]; then run cp "$HOME/.m2/repository/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar" target/gson.jar; fi

if [ -n "$KEYS" ]; then phase screen "${SEARCH[@]}" screen "$SCREEN_SEEDS" "$KEYS"; else phase screen "${SEARCH[@]}" screen "$SCREEN_SEEDS"; fi
phase ascent "${SEARCH[@]}" ascent "$SEEDS" "top:$TOP"
if [ "$SKIP_ES" = 1 ]; then say "es skipped (--skip-es)"; else phase es "${SEARCH[@]}" es "$SEEDS" "top:$TOP"; fi

if [ "$DRY" = 1 ]; then
  echo "[dry-run] ${JAVA[*]} diff tuning/best.json"
  echo "[dry-run] ${JAVA[*]} gate tuning/best.json"
  exit 0
fi
if [ -f tuning/best.json ]; then
  say "best candidate: tuning/best.json, against the defaults:"
  run "${JAVA[@]}" diff tuning/best.json
  if run "${JAVA[@]}" gate tuning/best.json; then say "gate PASSED: promote with Tune promote tuning/best.json"; else say "gate FAILED"; fi
else
  say "no candidate beat the parent: tuning/best.json was not written"
fi
rm -f "$BUDGET_FILE"
say "night run done after $(( ($(date +%s) - START) / 60 )) min"
