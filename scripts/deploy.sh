#!/usr/bin/env bash
# Pull, build, restart hf4all-planner on the configured port.
# Build runs as the invoking user (writable target/);
# kill + start runs as root via su -c (one password prompt).
set -euo pipefail

PROJECT_DIR="$HOME/planner/hf4all-planner"
LOG_FILE="$PROJECT_DIR/planner.log"
PORT=80

echo "==> [1/3] git pull"
cd "$PROJECT_DIR"
git pull --ff-only

echo "==> [2/3] mvn compile (as $(whoami))"
mvn -q compile

echo "==> [3/3] kill old, start new (root password needed)"
# All root-side work in ONE su -c so you only enter the password once.
# Variables expand in the OUTER shell ($PORT, $PROJECT_DIR, $LOG_FILE);
# anything that should expand inside the root shell is escaped (\$pids etc).
su -c "
    set -eu
    cd '$PROJECT_DIR'

    # --- kill running planner ---
    pids=\$(pgrep -f 'exec.args=$PORT' || true)
    if [ -n \"\$pids\" ]; then
        echo \"   killing PIDs: \$pids\"
        kill \$pids 2>/dev/null || true
        # wait up to 10s for port to free
        for i in \$(seq 1 10); do
            ss -ltn \"sport = :$PORT\" | grep -q LISTEN || break
            sleep 1
        done
        # if still bound, hard-kill
        if ss -ltn \"sport = :$PORT\" | grep -q LISTEN; then
            echo '   port still bound, sending SIGKILL'
            kill -9 \$pids 2>/dev/null || true
            sleep 1
        fi
    else
        echo '   no running planner found'
    fi

    # --- start new ---
    echo '   starting new JVM'
    nohup mvn -q exec:java@run -Dexec.args=$PORT \
          > '$LOG_FILE' 2>&1 < /dev/null &
    disown || true
    echo \"   pid=\$! (detaches once su exits)\"
"

echo
echo "==> done. Tail with:  tail -n+1 -f $LOG_FILE"
echo "    Health check:    curl -s http://localhost:$PORT/api/config | head -c 200"
