#!/usr/bin/env bash
# Runs on the server, started by deploy/deploy.sh (or deploy.ps1) after it uploaded the new jar
# to <dir>/incoming/: swaps the jar in, restarts the service and waits until the application
# reports itself up. If it does not come up, the previous jar is put back and started again.
# A service that is not enabled only gets the new jar and is left stopped.
#
#   remote-deploy.sh [dir] [service] [http-port]
#
# An account other than root needs to restart the service without a password, e.g. in
# /etc/sudoers.d/solax-manager-deploy:
#   pi ALL=(root) NOPASSWD: /usr/bin/systemctl restart solax-manager
set -euo pipefail

DIR="${1:-$HOME/solax-manager}"
SERVICE="${2:-solax-manager}"
HTTP_PORT="${3:-8080}"
WAIT_SECONDS=180
SUDO=""
((EUID == 0)) || SUDO="sudo -n"

NEW="$DIR/incoming/solax-manager.jar"
CURRENT="$DIR/solax-manager.jar"
PREVIOUS="$DIR/solax-manager.jar.previous"

healthy() {
  local deadline=$((SECONDS + WAIT_SECONDS))
  while ((SECONDS < deadline)); do
    if curl -fsS --max-time 5 "http://localhost:$HTTP_PORT/actuator/health" 2>/dev/null | grep -q '"UP"'; then
      return 0
    fi
    sleep 5
  done
  return 1
}

[[ -f "$NEW" ]] || { echo "No uploaded jar at $NEW" >&2; exit 1; }

if [[ -f "$CURRENT" ]]; then
  cp -p "$CURRENT" "$PREVIOUS"
fi
mv -f "$NEW" "$CURRENT"

if ! systemctl is-enabled --quiet "$SERVICE"; then
  echo "$SERVICE is not enabled: the new jar is in place, the service was not started"
  exit 0
fi

echo "Restarting $SERVICE with the new version"
$SUDO systemctl restart "$SERVICE"

if healthy; then
  echo "$SERVICE is up"
  exit 0
fi

echo "$SERVICE did not come up within ${WAIT_SECONDS}s" >&2
$SUDO journalctl -u "$SERVICE" -n 60 --no-pager 2>/dev/null || true

if [[ -f "$PREVIOUS" ]]; then
  echo "Rolling back to the previous version" >&2
  cp -p "$PREVIOUS" "$CURRENT"
  $SUDO systemctl restart "$SERVICE"
  if healthy; then
    echo "Previous version is up again" >&2
  else
    echo "The previous version did not come up either" >&2
  fi
fi
exit 1
