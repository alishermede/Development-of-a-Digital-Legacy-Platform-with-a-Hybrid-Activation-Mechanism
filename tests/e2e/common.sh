# shellcheck shell=bash
# shellcheck disable=SC2034 # used by the scripts that source this file
# Shared by up.sh and down.sh. Source it, do not run it.
set -euo pipefail
# Git Bash must not rewrite container paths such as /certs.
export MSYS_NO_PATHCONV=1
E2E_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && (pwd -W 2> /dev/null || pwd))
export E2E_DIR
REPO=${E2E_DIR%/tests/e2e}
STATE=$E2E_DIR/state
PROJECT=mura-e2e-repo
# Compose prefers variables of the shell to --env-file, so real values that someone exported must not get in.
unset DL_DB_PASSWORD DL_SERVER_SECRET DL_DEMO_TOKEN DL_DEMO_CLOCK_SPEED DL_TELEGRAM_BOT_USERNAME TELEGRAM_BOT_TOKEN \
  SMS_EMULATOR_BOT_TOKEN SMS_EMULATOR_DROP_RATE DL_WEB_ORIGINS DL_SMTP_HOST DL_SMTP_PORT DL_SMTP_USERNAME \
  DL_SMTP_PASSWORD COMPOSE_PROJECT_NAME COMPOSE_FILE COMPOSE_PROFILES COMPOSE_ENV_FILES
compose=(docker compose -p "$PROJECT" --project-directory "$REPO" --env-file "$STATE/stand.env"
  -f "$REPO/compose.yaml" -f "$REPO/compose.demo.yaml" -f "$REPO/compose.stand.yaml"
  -f "$E2E_DIR/compose.e2e.yaml")
die() { echo "FAIL: $*" >&2; exit 1; }
