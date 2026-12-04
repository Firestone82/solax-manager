#!/usr/bin/env bash
# Builds the application and deploys it to the Raspberry Pi over SSH: the jar and
# remote-deploy.sh go to <dir>/incoming/, then remote-deploy.sh swaps the jar in, restarts the
# service and rolls back when the new version does not come up.
#
#   deploy/deploy.sh             build (with tests) and deploy
#   deploy/deploy.sh --no-build  deploy backend/target/solax-manager.jar as it is
#   deploy/deploy.sh --skip-tests
#
# Settings (environment variables):
#   DEPLOY_HOST         default raspberrypi
#   DEPLOY_USER         default root
#   DEPLOY_PORT         default 22
#   DEPLOY_DIR          default /srv/SolaxManager
#   DEPLOY_SERVICE      default solax-manager
#   DEPLOY_KEY          default ~/.ssh/solax_manager_deploy (if it exists, else the ssh default)
#   DEPLOY_KNOWN_HOSTS  default ~/.ssh/solax_manager_known_hosts (if it exists)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST="${DEPLOY_HOST:-raspberrypi}"
USER_NAME="${DEPLOY_USER:-root}"
PORT="${DEPLOY_PORT:-22}"
DIR="${DEPLOY_DIR:-/srv/SolaxManager}"
SERVICE="${DEPLOY_SERVICE:-solax-manager}"
KEY="${DEPLOY_KEY:-$HOME/.ssh/solax_manager_deploy}"
KNOWN_HOSTS="${DEPLOY_KNOWN_HOSTS:-$HOME/.ssh/solax_manager_known_hosts}"

BUILD=1
MVN_ARGS=(-B -ntp verify)
for arg in "$@"; do
  case "$arg" in
    --no-build) BUILD=0 ;;
    --skip-tests) MVN_ARGS=(-B -ntp package -DskipTests) ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

SSH_OPTS=(-o BatchMode=yes)
[[ -f "$KEY" ]] && SSH_OPTS+=(-i "$KEY")
[[ -f "$KNOWN_HOSTS" ]] && SSH_OPTS+=(-o "UserKnownHostsFile=$KNOWN_HOSTS")
TARGET="$USER_NAME@$HOST"
JAR="$ROOT/backend/target/solax-manager.jar"

if ((BUILD)); then
  echo "Building"
  (cd "$ROOT" && ./mvnw "${MVN_ARGS[@]}")
fi
[[ -f "$JAR" ]] || { echo "No jar at $JAR" >&2; exit 1; }

echo "Uploading to $TARGET:$DIR"
ssh "${SSH_OPTS[@]}" -p "$PORT" "$TARGET" "mkdir -p '$DIR/incoming'"
scp "${SSH_OPTS[@]}" -P "$PORT" "$JAR" "$ROOT/deploy/remote-deploy.sh" "$TARGET:$DIR/incoming/"

echo "Switching over"
ssh "${SSH_OPTS[@]}" -p "$PORT" "$TARGET" "bash '$DIR/incoming/remote-deploy.sh' '$DIR' '$SERVICE'"
